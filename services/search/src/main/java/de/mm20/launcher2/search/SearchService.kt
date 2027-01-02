package de.mm20.launcher2.search

import android.util.Log
import de.mm20.launcher2.calculator.CalculatorRepository
import de.mm20.launcher2.data.customattrs.CustomAttributesRepository
import de.mm20.launcher2.data.customattrs.utils.withCustomLabels
import de.mm20.launcher2.profiles.Profile
import de.mm20.launcher2.profiles.ProfileManager
import de.mm20.launcher2.search.data.Calculator
import de.mm20.launcher2.search.data.UnitConverter
import de.mm20.launcher2.searchactions.SearchActionService
import de.mm20.launcher2.searchactions.actions.SearchAction
import de.mm20.launcher2.services.extensions.commands.ExtensionCommandRepository
import de.mm20.launcher2.services.extensions.commands.ExtensionCommandResult
import de.mm20.launcher2.unitconverter.UnitConverterRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope

interface SearchService {
    fun search(
        query: String,
        filters: SearchFilters,
        initialResults: SearchResults? = null,
    ): Flow<SearchResults>

    fun getAllApps(): Flow<AllAppsResults>
}

internal class SearchServiceImpl private constructor(
    private val appRepository: SearchableRepository<Application>,
    private val appShortcutRepository: SearchableRepository<AppShortcut>,
    private val calendarRepository: SearchableRepository<CalendarEvent>,
    private val contactRepository: SearchableRepository<Contact>,
    private val fileRepository: SearchableRepository<File>,
    private val articleRepository: SearchableRepository<Article>,
    private val locationRepository: SearchableRepository<Location>,
    private val unitConverterRepository: UnitConverterRepository,
    private val calculatorRepository: CalculatorRepository,
    private val websiteRepository: SearchableRepository<Website>,
    private val searchActionService: SearchActionService,
    private val customAttributesRepository: CustomAttributesRepository,
    private val profilesProvider: () -> Flow<List<Profile>>,
    private val extensionCommandRepository: ExtensionCommandRepository?,
    @Suppress("UNUSED_PARAMETER") marker: Unit,
) : SearchService {

    constructor(
        appRepository: SearchableRepository<Application>,
        appShortcutRepository: SearchableRepository<AppShortcut>,
        calendarRepository: SearchableRepository<CalendarEvent>,
        contactRepository: SearchableRepository<Contact>,
        fileRepository: SearchableRepository<File>,
        articleRepository: SearchableRepository<Article>,
        locationRepository: SearchableRepository<Location>,
        unitConverterRepository: UnitConverterRepository,
        calculatorRepository: CalculatorRepository,
        websiteRepository: SearchableRepository<Website>,
        searchActionService: SearchActionService,
        customAttributesRepository: CustomAttributesRepository,
        profileManager: ProfileManager,
        extensionCommandRepository: ExtensionCommandRepository? = null,
    ) : this(
        appRepository = appRepository,
        appShortcutRepository = appShortcutRepository,
        calendarRepository = calendarRepository,
        contactRepository = contactRepository,
        fileRepository = fileRepository,
        articleRepository = articleRepository,
        locationRepository = locationRepository,
        unitConverterRepository = unitConverterRepository,
        calculatorRepository = calculatorRepository,
        websiteRepository = websiteRepository,
        searchActionService = searchActionService,
        customAttributesRepository = customAttributesRepository,
        profilesProvider = { profileManager.profiles },
        extensionCommandRepository = extensionCommandRepository,
        marker = Unit,
    )

    companion object {
        internal fun createForTesting(
            appRepository: SearchableRepository<Application>,
            appShortcutRepository: SearchableRepository<AppShortcut>,
            calendarRepository: SearchableRepository<CalendarEvent>,
            contactRepository: SearchableRepository<Contact>,
            fileRepository: SearchableRepository<File>,
            articleRepository: SearchableRepository<Article>,
            locationRepository: SearchableRepository<Location>,
            unitConverterRepository: UnitConverterRepository,
            calculatorRepository: CalculatorRepository,
            websiteRepository: SearchableRepository<Website>,
            searchActionService: SearchActionService,
            customAttributesRepository: CustomAttributesRepository,
            profilesProvider: () -> Flow<List<Profile>>,
            extensionCommandRepository: ExtensionCommandRepository? = null,
        ): SearchServiceImpl = SearchServiceImpl(
            appRepository = appRepository,
            appShortcutRepository = appShortcutRepository,
            calendarRepository = calendarRepository,
            contactRepository = contactRepository,
            fileRepository = fileRepository,
            articleRepository = articleRepository,
            locationRepository = locationRepository,
            unitConverterRepository = unitConverterRepository,
            calculatorRepository = calculatorRepository,
            websiteRepository = websiteRepository,
            searchActionService = searchActionService,
            customAttributesRepository = customAttributesRepository,
            profilesProvider = profilesProvider,
            extensionCommandRepository = extensionCommandRepository,
            marker = Unit,
        )
    }

    override fun search(
        query: String,
        filters: SearchFilters,
        initialResults: SearchResults?,
    ): Flow<SearchResults> = flow {
        supervisorScope {
            val results = MutableStateFlow(
                initialResults?.let {
                    it.copy(
                        apps = if (filters.apps) it.apps else null,
                        shortcuts = if (filters.shortcuts) it.shortcuts else null,
                        contacts = if (filters.contacts) it.contacts else null,
                        calendars = if (filters.events) it.calendars else null,
                        files = if (filters.files) it.files else null,
                        calculators = if (filters.tools) it.calculators else null,
                        unitConverters = if (filters.tools) it.unitConverters else null,
                        websites = if (filters.websites) it.websites else null,
                        wikipedia = if (filters.articles) it.wikipedia else null,
                        locations = if (filters.places) it.locations else null,
                    )
                }
                    ?: SearchResults())

            val customAttrResults = customAttributesRepository.search(query)
                .map { items ->
                    val apps = mutableListOf<Application>()
                    val shortcuts = mutableListOf<AppShortcut>()
                    val contacts = mutableListOf<Contact>()
                    val events = mutableListOf<CalendarEvent>()
                    val files = mutableListOf<File>()
                    val unitConverters = mutableListOf<UnitConverter>()
                    val websites = mutableListOf<Website>()
                    val wikipedia = mutableListOf<Article>()
                    val locations = mutableListOf<Location>()
                    val searchActions = mutableListOf<SearchAction>()
                    for (it in items) {
                        when (it) {
                            is Application -> if (filters.apps) apps.add(it)
                            is AppShortcut -> if (filters.shortcuts) shortcuts.add(it)
                            is Contact -> if (filters.contacts) contacts.add(it)
                            is CalendarEvent -> if (filters.events) events.add(it)
                            is File -> if (filters.files) files.add(it)
                            is UnitConverter -> if (filters.tools) unitConverters.add(it)
                            is Website -> if (filters.websites) websites.add(it)
                            is Article -> if (filters.articles) wikipedia.add(it)
                            is Location -> if (filters.places) locations.add(it)
                            is SearchAction -> searchActions.add(it)
                        }
                    }
                    SearchResults(
                        apps = apps,
                        shortcuts = shortcuts,
                        contacts = contacts,
                        calendars = events,
                        files = files,
                        unitConverters = unitConverters,
                        websites = websites,
                        wikipedia = wikipedia,
                        locations = locations,
                        searchActions = searchActions,
                    )
                }
                .onStart { emit(SearchResults()) }
                .shareIn(this, SharingStarted.WhileSubscribed(), 1)

            launch {
                searchActionService.search(query)
                    .collectLatest { r ->
                        results.update {
                            it.copy(searchActions = r)
                        }
                    }
            }
            if (extensionCommandRepository != null) {
                launch {
                    extensionCommandRepository.search(query)
                        .collectLatest { r ->
                            results.update {
                                it.copy(extensionCommands = r)
                            }
                        }
                }
            }
            if (filters.apps) {
                launch {
                    appRepository.search(query, false)
                        .combine(customAttrResults) { apps, customAttrs ->
                            if (!customAttrs.apps.isNullOrEmpty()) apps + customAttrs.apps
                            else apps
                        }
                        .withCustomLabels(customAttributesRepository)
                        .distinctUntilChanged()
                        .collectLatest { r ->
                            results.update {
                                it.copy(apps = r)
                            }
                        }
                }
            }
            if (filters.shortcuts) {
                launch {
                    appShortcutRepository.search(query, false)
                        .combine(customAttrResults) { shortcuts, customAttrs ->
                            if (!customAttrs.shortcuts.isNullOrEmpty()) shortcuts + customAttrs.shortcuts
                            else shortcuts
                        }
                        .withCustomLabels(customAttributesRepository)
                        .distinctUntilChanged()
                        .collectLatest { r ->
                            results.update {
                                it.copy(shortcuts = r)
                            }
                        }
                }
            }
            if (filters.contacts) {
                launch {
                    contactRepository.search(query, false)
                        .combine(customAttrResults) { contacts, customAttrs ->
                            if (!customAttrs.contacts.isNullOrEmpty()) contacts + customAttrs.contacts
                            else contacts
                        }
                        .withCustomLabels(customAttributesRepository)
                        .distinctUntilChanged()
                        .collectLatest { r ->
                            results.update {
                                it.copy(contacts = r)
                            }
                        }
                }
            }
            if (filters.events) {
                launch {
                    calendarRepository.search(query, false)
                        .combine(customAttrResults) { calendars, customAttrs ->
                            if (!customAttrs.calendars.isNullOrEmpty()) calendars + customAttrs.calendars
                            else calendars
                        }
                        .withCustomLabels(customAttributesRepository)
                        .distinctUntilChanged()
                        .collectLatest { r ->
                            results.update {
                                it.copy(calendars = r)
                            }
                        }
                }
            }
            if (filters.tools) {
                launch {
                    calculatorRepository.search(query).collectLatest { r ->
                        results.update {
                            it.copy(calculators = r?.let { listOf(it) }
                                ?: listOf())
                        }
                    }
                }
                launch {
                    unitConverterRepository.search(query)
                        .collectLatest { r ->
                            results.update {
                                it.copy(unitConverters = r?.let { listOf(it) }
                                    ?: listOf())
                            }
                        }
                }
            }
            // Kluzo is 100% offline: website and Wikipedia online search providers are disabled.
            if (filters.places) {
                launch {
                    delay(250)
                    locationRepository.search(query, false)
                        .combine(customAttrResults) { locations, customAttrs ->
                            if (!customAttrs.locations.isNullOrEmpty()) locations + customAttrs.locations
                            else locations
                        }
                        .withCustomLabels(customAttributesRepository)
                        .distinctUntilChanged()
                        .collectLatest { r ->
                            results.update {
                                it.copy(locations = r)
                            }
                        }
                }
            }
            if (filters.files) {
                launch {
                    fileRepository.search(
                        query,
                        false
                    )
                        .combine(customAttrResults) { files, customAttrs ->
                            if (!customAttrs.files.isNullOrEmpty()) files + customAttrs.files
                            else files
                        }
                        .withCustomLabels(customAttributesRepository)
                        .distinctUntilChanged()
                        .collectLatest { r ->
                            results.update {
                                it.copy(files = r)
                            }
                        }
                }
            }
            emitAll(results)
        }
    }

    override fun getAllApps(): Flow<AllAppsResults> {
        return profilesProvider().flatMapLatest { profiles ->
            val standardProfile = profiles.find { it.type == Profile.Type.Personal }
            val workProfile = profiles.find { it.type == Profile.Type.Work }
            val privateSpace = profiles.find { it.type == Profile.Type.Private }
            appRepository.search("", false)
                .withCustomLabels(customAttributesRepository)
                .map { apps ->
                    val standardProfileApps = mutableListOf<Application>()
                    val workProfileApps = mutableListOf<Application>()
                    val privateSpaceApps = mutableListOf<Application>()
                    for (app in apps) {
                        when {
                            standardProfile != null && app.user == standardProfile.userHandle -> standardProfileApps.add(
                                app
                            )

                            workProfile != null && app.user == workProfile.userHandle -> workProfileApps.add(
                                app
                            )

                            privateSpace != null && app.user == privateSpace.userHandle -> privateSpaceApps.add(
                                app
                            )

                            else -> {
                                Log.w(
                                    "MM20",
                                    "App ${app.label} does not belong to any known profile. Ignoring."
                                )
                            }
                        }
                    }

                    AllAppsResults(
                        standardProfileApps = standardProfileApps.sorted(),
                        workProfileApps = workProfileApps.sorted(),
                        privateSpaceApps = privateSpaceApps.sorted(),
                    )
                }
        }
    }
}

data class SearchResults(
    val apps: List<Application>? = null,
    val shortcuts: List<AppShortcut>? = null,
    val contacts: List<Contact>? = null,
    val calendars: List<CalendarEvent>? = null,
    val files: List<File>? = null,
    val calculators: List<Calculator>? = null,
    val unitConverters: List<UnitConverter>? = null,
    val websites: List<Website>? = null,
    val wikipedia: List<Article>? = null,
    val locations: List<Location>? = null,
    val searchActions: List<SearchAction>? = null,
    val extensionCommands: List<ExtensionCommandResult>? = null,
)

data class AllAppsResults(
    val standardProfileApps: List<Application>,
    val workProfileApps: List<Application>,
    val privateSpaceApps: List<Application>,
)

fun SearchResults.toList(): List<Searchable> {
    return listOfNotNull(
        extensionCommands,
        apps,
        shortcuts,
        contacts,
        calendars,
        files,
        calculators,
        unitConverters,
        websites,
        wikipedia,
        searchActions,
    ).flatten()
}