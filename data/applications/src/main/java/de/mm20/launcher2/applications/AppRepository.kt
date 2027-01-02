package de.mm20.launcher2.applications

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.os.Process
import android.os.UserHandle
import de.mm20.launcher2.events.PackageInvalidationEvent
import de.mm20.launcher2.events.PackagesInvalidationEvent
import de.mm20.launcher2.events.SystemEventBus
import de.mm20.launcher2.profiles.Profile
import de.mm20.launcher2.profiles.ProfileManager
import de.mm20.launcher2.search.Application
import de.mm20.launcher2.search.SearchableRepository
import de.mm20.launcher2.search.StringNormalizer
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

interface AppRepository : SearchableRepository<Application> {
    fun findOne(
        packageName: String,
        user: UserHandle,
    ): Flow<Application?>

    fun findMany(): Flow<ImmutableList<Application>>
}

internal class AppRepositoryImpl(
    private val context: Context,
    private val profileManager: ProfileManager,
    private val systemEventBus: SystemEventBus,
    private val stringNormalizer: StringNormalizer,
) : AppRepository {
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    private val launcherApps =
        context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as LauncherApps

    private val searchIndex = AppSearchIndex<LauncherApp>(stringNormalizer)

    private val indexedApps = MutableStateFlow<List<PreNormalizedAppEntry<LauncherApp>>>(emptyList())

    private val profiles = profileManager.unlockedProfiles

    private val mutex = Mutex()

    init {
        scope.launch {
            systemEventBus.events
                .collect { event ->
                    when (event) {
                        is PackagesInvalidationEvent -> {
                            mutex.withLock {
                                val apps = indexedApps.value.toMutableList()
                                for (packageName in event.packageNames) {
                                    apps.removeAll { packageName == it.item.componentName.packageName && it.item.user == event.user }
                                    apps.addAll(getApplications(packageName, event.user))
                                }
                                indexedApps.value = apps
                            }
                        }

                        is PackageInvalidationEvent -> {
                            mutex.withLock {
                                val apps = indexedApps.value.toMutableList()
                                apps.removeAll { event.packageName == it.item.componentName.packageName && it.item.user == event.user }
                                apps.addAll(getApplications(event.packageName, event.user))
                                indexedApps.value = apps
                            }
                        }

                        else -> {}
                    }
                }
        }

        scope.launch {
            profiles.runningFold<List<Profile>, Pair<List<Profile>?, List<Profile>?>>(null to null) { acc, value ->
                acc.second to value
            }.collectLatest { (prev, curr) ->
                if (curr == null) return@collectLatest
                if (prev == null) {
                    curr.forEach { addProfile(it) }
                } else {
                    val added = curr - prev
                    val removed = prev - curr
                    added.forEach { addProfile(it) }
                    removed.forEach { removeProfile(it) }
                }
            }
        }
    }

    private suspend fun addProfile(profile: Profile) {
        mutex.withLock {
            val apps = indexedApps.value.toMutableList()
            apps.addAll(getApplications(null, profile.userHandle))
            indexedApps.value = apps
        }
    }

    private fun removeProfile(profile: Profile) {
        scope.launch {
            mutex.withLock {
                val apps = indexedApps.value.toMutableList()
                apps.removeAll { it.item.user == profile.userHandle }
                indexedApps.value = apps
            }
        }
    }

    private fun getApplications(
        packageName: String?,
        userHandle: UserHandle,
    ): List<PreNormalizedAppEntry<LauncherApp>> {
        if (packageName == context.packageName) return emptyList()

        return try {
            launcherApps.getActivityList(packageName, userHandle)
                .mapNotNull { getApplication(it) }
                .map { toIndexedEntry(it) }
        } catch (e: SecurityException) {
            emptyList()
        }
    }

    private fun toIndexedEntry(app: LauncherApp): PreNormalizedAppEntry<LauncherApp> {
        val aliases = AppKeywordExtractor.extractAliases(
            className = app.componentName.className,
            targetActivity = app.targetActivity,
            labelOverride = app.labelOverride,
        )
        val keywords = AppKeywordExtractor.extractKeywords(
            packageName = app.componentName.packageName,
            label = app.label,
        )
        return searchIndex.createEntry(
            item = app,
            label = app.label,
            aliases = aliases,
            keywords = keywords,
        )
    }

    private fun getApplication(
        launcherActivityInfo: LauncherActivityInfo
    ): LauncherApp? {
        if (launcherActivityInfo.applicationInfo.packageName == context.packageName && !context.packageName.endsWith(
                ".debug"
            )
        ) return null
        return LauncherApp(context, launcherActivityInfo)
    }

    override fun findOne(
        packageName: String,
        user: UserHandle,
    ): Flow<Application?> {
        return indexedApps.map { entries ->
            entries.firstOrNull {
                it.item.componentName.packageName == packageName && it.item.user == user
            }?.item
        }
    }

    override fun findMany(): Flow<ImmutableList<Application>> {
        return indexedApps.map { entries -> entries.map { it.item }.toImmutableList() }
    }

    override fun search(query: String, allowNetwork: Boolean): Flow<ImmutableList<LauncherApp>> {
        return indexedApps.map { entries ->
            withContext(Dispatchers.Default) {
                val appResults = mutableListOf<LauncherApp>()
                if (query.isEmpty()) {
                    appResults.addAll(entries.map { it.item })
                } else {
                    val refreshed = searchIndex.refreshIfNormalizerChanged(entries)
                    if (refreshed !== entries) {
                        indexedApps.compareAndSet(entries, refreshed)
                    }
                    appResults.addAll(
                        searchIndex.scoreEntries(refreshed, query)
                            .map { (app, score) -> app.copy(score = score) }
                    )

                    val componentName = ComponentName.unflattenFromString(query)
                    getActivityByComponentName(componentName)?.let { appResults.add(it) }
                }
                appResults.sort()
                appResults.toImmutableList()
            }
        }
    }

    private fun getActivityByComponentName(componentName: ComponentName?): LauncherApp? {
        componentName ?: return null
        val intent = Intent().setComponent(componentName)
        val lai = launcherApps.resolveActivity(intent, Process.myUserHandle())
        return lai?.let {
            LauncherApp(context, lai)
        }
    }
}