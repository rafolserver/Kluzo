package de.mm20.launcher2.search

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.UserHandle
import de.mm20.launcher2.calculator.CalculatorRepository
import de.mm20.launcher2.data.customattrs.CustomAttributesRepository
import de.mm20.launcher2.data.customattrs.CustomIcon
import de.mm20.launcher2.data.customattrs.CustomLabel
import de.mm20.launcher2.data.customattrs.CustomLabelsAndTagsSnapshot
import de.mm20.launcher2.icons.StaticLauncherIcon
import de.mm20.launcher2.search.data.Calculator
import de.mm20.launcher2.search.data.UnitConverter
import de.mm20.launcher2.searchactions.SearchActionService
import de.mm20.launcher2.searchactions.actions.SearchAction
import de.mm20.launcher2.searchactions.builders.CustomWebsearchActionBuilder
import de.mm20.launcher2.searchactions.builders.SearchActionBuilder
import de.mm20.launcher2.unitconverter.UnitConverterRepository
import de.mm20.launcher2.unitconverter.converters.Converter
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.io.File as JavaFile

@OptIn(ExperimentalCoroutinesApi::class)
class SearchServiceLatencyTest {

    private data class FakeApp(
        override val key: String,
        override val label: String,
        override val labelOverride: String? = null,
    ) : Application {
        override val componentName: ComponentName
            get() = error("Unused in search latency test")
        override val isSuspended: Boolean = false
        override val user: UserHandle
            get() = error("Unused in search latency test")
        override val versionName: String = "1.0"
        override val canUninstall: Boolean = false
        override val canShareApk: Boolean = false
        override val preferDetailsOverLaunch: Boolean = false
        override val domain: String = "app"
        override fun overrideLabel(label: String): SavableSearchable = copy(labelOverride = label)
        override fun launch(context: Context, options: Bundle?): Boolean = false
        override fun uninstall(context: Context) {}
        override fun openAppDetails(context: Context) {}
        override fun getPlaceholderIcon(context: Context): StaticLauncherIcon =
            error("Unused in search latency test")
        override fun getSerializer(): SearchableSerializer =
            error("Unused in search latency test")
    }

    private fun <T : Searchable> emptyRepo(): SearchableRepository<T> = object : SearchableRepository<T> {
        override fun search(query: String, allowNetwork: Boolean): Flow<ImmutableList<T>> =
            flowOf(persistentListOf())
    }

    private class SlowCustomAttributesRepository(
        snapshot: CustomLabelsAndTagsSnapshot,
        private val searchGate: CompletableDeferred<ImmutableList<SavableSearchable>>,
    ) : CustomAttributesRepository {
        override val customLabelsAndTags: StateFlow<CustomLabelsAndTagsSnapshot> =
            MutableStateFlow(snapshot)

        override fun search(query: String): Flow<ImmutableList<SavableSearchable>> = flow {
            emit(searchGate.await())
        }

        override fun getCustomIcon(searchable: SavableSearchable): Flow<CustomIcon?> = emptyFlow()
        override fun setCustomIcon(searchable: SavableSearchable, icon: CustomIcon?) {}
        override fun getCustomLabels(items: List<SavableSearchable>): Flow<List<CustomLabel>> = emptyFlow()
        override fun setCustomLabel(searchable: SavableSearchable, label: String) {}
        override fun clearCustomLabel(searchable: SavableSearchable) {}
        override fun setTags(searchable: SavableSearchable, tags: List<String>) {}
        override fun getTags(searchable: SavableSearchable): Flow<List<String>> = emptyFlow()
        override fun getAllTags(startsWith: String?): Flow<List<String>> = emptyFlow()
        override fun getItemsForTag(tag: String): Flow<List<SavableSearchable>> = emptyFlow()
        override fun setItemsForTag(tag: String, items: List<SavableSearchable>): Job = Job()
        override fun addTag(item: SavableSearchable, tag: String) {}
        override fun renameTag(oldName: String, newName: String): Job = Job()
        override fun deleteTag(tag: String): Job = Job()
        override suspend fun cleanupDatabase(): Int = 0
        override suspend fun backup(toDir: JavaFile) {}
        override suspend fun restore(fromDir: JavaFile) {}
    }

    @Test
    fun emitsAppResultsImmediatelyWithoutWaitingForCustomAttributesSearch() = runTest {
        val searchGate = CompletableDeferred<ImmutableList<SavableSearchable>>()
        val fastApp = FakeApp(key = "app://fast", label = "Original")
        val taggedApp = FakeApp(key = "app://tagged", label = "Tagged App")

        val customAttrs = SlowCustomAttributesRepository(
            snapshot = CustomLabelsAndTagsSnapshot(
                labelsByKey = mapOf("app://fast" to "Renomeado"),
            ),
            searchGate = searchGate,
        )

        val service = SearchServiceImpl.createForTesting(
            appRepository = object : SearchableRepository<Application> {
                override fun search(query: String, allowNetwork: Boolean): Flow<ImmutableList<Application>> =
                    flowOf(persistentListOf(fastApp))
            },
            appShortcutRepository = emptyRepo(),
            calendarRepository = emptyRepo(),
            contactRepository = emptyRepo(),
            fileRepository = emptyRepo(),
            articleRepository = emptyRepo(),
            locationRepository = emptyRepo(),
            unitConverterRepository = object : UnitConverterRepository {
                override fun search(query: String): Flow<UnitConverter?> = flowOf(null)
                override suspend fun getAvailableConverters(includeCurrencies: Boolean): List<Converter> = emptyList()
            },
            calculatorRepository = object : CalculatorRepository {
                override fun search(query: String): Flow<Calculator?> = flowOf(null)
            },
            websiteRepository = emptyRepo(),
            searchActionService = object : SearchActionService {
                override suspend fun search(query: String): Flow<ImmutableList<SearchAction>> =
                    flowOf(persistentListOf())
                override fun getSearchActionBuilders(): Flow<List<SearchActionBuilder>> = emptyFlow()
                override fun getDisabledActionBuilders(): Flow<List<SearchActionBuilder>> = emptyFlow()
                override fun saveSearchActionBuilders(builders: List<SearchActionBuilder>) {}
                override suspend fun importWebsearch(url: String, iconSize: Int): CustomWebsearchActionBuilder? = null
                override suspend fun getSearchActivities(): List<ComponentName> = emptyList()
                override suspend fun createIcon(uri: Uri, size: Int): String? = null
            },
            customAttributesRepository = customAttrs,
            profilesProvider = { flowOf(emptyList()) },
        )

        val filters = SearchFilters(
            apps = true,
            shortcuts = false,
            contacts = false,
            events = false,
            files = false,
            tools = false,
            websites = false,
            articles = false,
            places = false,
        )

        val emitted = mutableListOf<SearchResults>()
        val collectJob = backgroundScope.launch {
            service.search("ori", filters).collect { emitted.add(it) }
        }
        runCurrent()

        // Must already emit app results with the cached custom label even though searchGate never completed!
        val firstApps = emitted.lastOrNull { it.apps != null }?.apps
        assertNotNull(firstApps)
        assertEquals(listOf("app://fast"), firstApps!!.map { it.key })
        assertEquals(listOf("Renomeado"), firstApps.map { it.labelOverride })

        // Once slow custom attributes search finishes, late match merges cleanly
        searchGate.complete(listOf<SavableSearchable>(taggedApp).toImmutableList())
        runCurrent()

        val mergedApps = emitted.last().apps!!
        assertEquals(listOf("app://fast", "app://tagged"), mergedApps.map { it.key })
        collectJob.cancel()
    }

    @Test
    fun emitsAppsImmediatelyWhileExtensionCommandsAreSlow() = runTest {
        val extGate = CompletableDeferred<List<de.mm20.launcher2.services.extensions.commands.ExtensionCommandResult>>()
        val fastApp = FakeApp(key = "app://fast", label = "Fast App")
        val cmdResult = de.mm20.launcher2.services.extensions.commands.ExtensionCommandResult(
            extensionId = "com.rafol.kluzo.agua",
            extensionName = "Água",
            commandId = "agua_add",
            id = "cmd-1",
            title = "Registrar +300 ml",
            action = de.mm20.launcher2.services.extensions.commands.ExtensionCommandAction("add"),
        )
        val extRepo = object : de.mm20.launcher2.services.extensions.commands.ExtensionCommandRepository {
            override fun search(query: String) = flow { emit(extGate.await()) }
            override suspend fun executeAction(
                result: de.mm20.launcher2.services.extensions.commands.ExtensionCommandResult
            ) = error("Unused")
        }

        val service = SearchServiceImpl.createForTesting(
            appRepository = object : SearchableRepository<Application> {
                override fun search(query: String, allowNetwork: Boolean): Flow<ImmutableList<Application>> =
                    flowOf(persistentListOf(fastApp))
            },
            appShortcutRepository = emptyRepo(),
            calendarRepository = emptyRepo(),
            contactRepository = emptyRepo(),
            fileRepository = emptyRepo(),
            articleRepository = emptyRepo(),
            locationRepository = emptyRepo(),
            unitConverterRepository = object : UnitConverterRepository {
                override fun search(query: String): Flow<UnitConverter?> = flowOf(null)
                override suspend fun getAvailableConverters(includeCurrencies: Boolean): List<Converter> = emptyList()
            },
            calculatorRepository = object : CalculatorRepository {
                override fun search(query: String): Flow<Calculator?> = flowOf(null)
            },
            websiteRepository = emptyRepo(),
            searchActionService = object : SearchActionService {
                override suspend fun search(query: String): Flow<ImmutableList<SearchAction>> =
                    flowOf(persistentListOf())
                override fun getSearchActionBuilders(): Flow<List<SearchActionBuilder>> = emptyFlow()
                override fun getDisabledActionBuilders(): Flow<List<SearchActionBuilder>> = emptyFlow()
                override fun saveSearchActionBuilders(builders: List<SearchActionBuilder>) {}
                override suspend fun importWebsearch(url: String, iconSize: Int): CustomWebsearchActionBuilder? = null
                override suspend fun getSearchActivities(): List<ComponentName> = emptyList()
                override suspend fun createIcon(uri: Uri, size: Int): String? = null
            },
            customAttributesRepository = SlowCustomAttributesRepository(
                snapshot = CustomLabelsAndTagsSnapshot(),
                searchGate = CompletableDeferred(persistentListOf()),
            ),
            profilesProvider = { flowOf(emptyList()) },
            extensionCommandRepository = extRepo,
        )

        val filters = SearchFilters(
            apps = true,
            shortcuts = false,
            contacts = false,
            events = false,
            files = false,
            tools = false,
            websites = false,
            articles = false,
            places = false,
        )

        val emitted = mutableListOf<SearchResults>()
        val collectJob = backgroundScope.launch {
            service.search("agua 300", filters).collect { emitted.add(it) }
        }
        runCurrent()

        assertEquals(listOf("app://fast"), emitted.lastOrNull { it.apps != null }?.apps?.map { it.key })

        extGate.complete(listOf(cmdResult))
        runCurrent()

        assertEquals(listOf("cmd-1"), emitted.last().extensionCommands?.map { it.id })
        collectJob.cancel()
    }
}
