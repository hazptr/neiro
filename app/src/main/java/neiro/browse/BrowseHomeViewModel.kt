package neiro.browse

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.extension.model.InstallStep
import eu.kanade.tachiyomi.util.system.LocaleHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.WhileSubscribed
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import mihon.domain.extension.interactor.GetExtensionStores
import mihon.domain.extension.model.ContentWarning
import mihon.domain.extension.model.ExtensionStore
import neiro.downloads.DownloadLocation
import neiro.downloads.FolderRequest
import neiro.extension.ExtensionAutoUpdates
import neiro.extension.ExtensionUpdates
import neiro.library.HiddenSeries
import neiro.setup.InstallPermission
import neiro.setup.MissingSources
import tachiyomi.core.common.preference.getAndSet
import tachiyomi.domain.source.model.Source
import tachiyomi.domain.source.repository.SourceRepository
import tachiyomi.source.local.isLocal
import kotlin.time.Duration.Companion.seconds

/**
 * Browse's one screen: the installed sources (Mihon's source list, all languages), the installed and the stores'
 * extensions (Mihon's [ExtensionManager]) and the settings that shape them. Installs go through the extension
 * manager like Mihon's Extensions tab did, with their steps kept here.
 */
@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
class BrowseHomeViewModel(
    private val extensionManager: ExtensionManager,
    private val sourceRepository: SourceRepository,
    private val sourcePreferences: SourcePreferences,
    private val browsePreferences: BrowsePreferences,
    private val browseLanguages: BrowseLanguages,
    getExtensionStores: GetExtensionStores,
    private val installPermission: InstallPermission,
    private val autoUpdates: ExtensionAutoUpdates,
    private val location: DownloadLocation,
    private val folderRequest: FolderRequest,
    missingSources: MissingSources,
) : ViewModel() {

    private val steps = MutableStateFlow<Map<String, InstallStep>>(emptyMap())

    /** Packages Android doesn't let the app install. */
    private val refused = MutableStateFlow<Set<String>>(emptySet())
    private val isRefreshing = MutableStateFlow(false)
    private val chosen = MutableStateFlow<String?>(null)
    private val updates =
        ExtensionUpdates(extensionManager, installPermission, steps, refused, autoUpdates.runningPackages)

    /** Names of the extensions updated by themselves since [updatedSeen]. */
    val updated: StateFlow<List<String>> = autoUpdates.updated

    private val extensions: Flow<Extensions> = combine(
        extensionManager.loadedExtensionsFlow,
        extensionManager.notLoadedExtensionsFlow,
        extensionManager.availableExtensionsFlow,
        getExtensionStores.subscribe(),
        browsePreferences.extensionSources(),
    ) { loaded, notLoaded, available, stores, remembered ->
        Extensions(loaded, loaded + notLoaded, available, stores, remembered)
    }

    private val settings: Flow<Settings> = combine(
        browseLanguages.changes(),
        sourcePreferences.disabledSources.changes(),
        combine(sourcePreferences.pinnedSources.changes(), browsePreferences.pinOrder()) { pinned, order ->
            pinned.mapNotNullTo(HashSet()) { it.toLongOrNull() } to order
        },
        browsePreferences.hiddenStores.changes(),
        combine(
            sourcePreferences.enabledContentWarnings.changes(),
            browsePreferences.showAdultOffers.changes(),
        ) { warnings, showAdult -> warnings to showAdult },
    ) { languages, disabled, (pinned, order), hiddenStores, (warnings, showAdult) ->
        Settings(
            languages = languages,
            hiddenSources = disabled.mapNotNullTo(HashSet()) { it.toLongOrNull() },
            pinnedIds = pinned,
            pinOrder = order,
            hiddenStores = hiddenStores,
            contentWarnings = warnings,
            showAdultOffers = showAdult,
        )
    }

    private val inLibrary: Flow<Map<Long, Int?>> = sourceRepository.getSourcesWithFavoriteCount().let { all ->
        combine(all, HiddenSeries.sourceCounts(all) { it.id }, ::libraryCounts)
    }

    private val content: Flow<BrowseHomeState> = combine(
        sourceRepository.getSources(),
        extensions,
        settings,
        inLibrary,
        missingSources.hasSources,
    ) { sources, extensions, settings, inLibrary, hasSources ->
        val extensionOf = buildMap {
            extensions.loaded.forEach { ext -> ext.sources.forEach { put(it.id, ext.pkgName to ext.name) } }
        }
        val languageOrder = languageOrder(settings.languages.enabled, settings.languages.before.orEmpty()) {
            LocaleHelper.getLocalizedDisplayName(it)
        }
        // Every source's row, hidden ones and all languages included, for search and the sheets
        val entryOf = entriesBySource(
            groupSources(
                sources = sources,
                extensionOf = extensionOf,
                enabledLanguages = sources.mapTo(HashSet()) { it.lang },
                hiddenSources = emptySet(),
                selected = null,
                languageOrder = languageOrder,
            ),
        )
        val installedPackages = extensions.installed.mapTo(HashSet()) { it.pkgName }
        val allOffers = storeOffers(extensions.available, installedPackages, hiddenStores = emptySet()) {
            it.contentWarning in settings.contentWarnings
        }
        val offers = allOffers.filter { it.store.indexUrl !in settings.hiddenStores }
        val (browsable, hasAdult) = browsableOffers(offers, settings.showAdultOffers)
        val names = sources.associate { it.id to it.name }
        val byId = sources.associateBy { it.id }
        BrowseHomeState(
            isLoading = false,
            hasSources = hasSources,
            sources = sources,
            extensionOf = extensionOf,
            languageOrder = languageOrder,
            entryOf = entryOf,
            loaded = extensions.loaded.associateBy { it.pkgName },
            sourceless = sourcelessEntries(extensions.loaded, extensionOf),
            installed = extensions.installed,
            installedPackages = installedPackages,
            available = extensions.available,
            allOffers = allOffers,
            offers = offers,
            browsableOffers = browsable,
            hasAdultOffers = hasAdult,
            stores = extensions.stores,
            enabledLanguages = settings.languages.enabled,
            languagesBefore = settings.languages.before,
            hiddenSources = settings.hiddenSources,
            pinned = pinOrder(settings.pinnedIds, settings.pinOrder) { names[it].orEmpty() }.mapNotNull { byId[it] },
            hiddenStores = settings.hiddenStores,
            showAdultOffers = settings.showAdultOffers,
            inLibrary = inLibrary,
            remembered = extensions.remembered,
        )
    }

    /** What an install changes comes last: each of its steps would build the lists again. */
    internal val state: StateFlow<BrowseHomeState> = combine(
        content,
        steps,
        isRefreshing,
        refused,
        combine(
            autoUpdates.runningPackages,
            autoUpdates.updatingThemselves(extensionManager.loadedExtensionsFlow),
            chosen,
            ::Triple,
        ),
    ) { content, steps, refreshing, refused, (autoUpdating, updatingThemselves, chosen) ->
        content.copy(
            steps = steps,
            isRefreshing = refreshing,
            refused = refused,
            autoUpdating = autoUpdating,
            updatingThemselves = updatingThemselves,
            chosen = chosen,
        ).apply { workOut() }
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5.seconds), BrowseHomeState())

    init {
        // The app refreshes the stores as it starts; refresh here only when that hasn't happened
        if (extensionManager.availableExtensionsFlow.value.isEmpty()) refresh()
        viewModelScope.launch(Dispatchers.IO) {
            extensionManager.loadedExtensionsFlow.collect(browsePreferences::rememberSources)
        }
    }

    fun refresh() {
        viewModelScope.launch(Dispatchers.IO) {
            isRefreshing.value = true
            extensionManager.findAvailableExtensions()
            isRefreshing.value = false
        }
    }

    /** Lists only a language or the [UPDATES]; null for all. */
    fun choose(choice: String?) {
        chosen.value = choice
    }

    fun updatedSeen() = autoUpdates.clearUpdated()

    /** Whether [source] can't be opened before the user picked a folder for it ([askForFolder]). */
    fun needsFolder(source: Source): Boolean = source.isLocal() && !location.hasFolder()

    fun askForFolder() = folderRequest.ask()

    fun togglePin(source: Source) {
        val pinned = "${source.id}" !in sourcePreferences.pinnedSources.get()
        sourcePreferences.pinnedSources.getAndSet { if (pinned) it + "${source.id}" else it - "${source.id}" }
        browsePreferences.setPinned(source.id, pinned)
    }

    /** Hides [sources] when one of them shows, shows them all otherwise. */
    fun toggleHidden(sources: List<Source>) {
        val ids = sources.map { "${it.id}" }
        sourcePreferences.disabledSources.getAndSet { hidden ->
            if (ids.all { it in hidden }) hidden - ids.toSet() else hidden + ids
        }
    }

    fun toggleLanguage(language: String) = browseLanguages.toggle(language)

    fun setAllLanguages(isAll: Boolean) = browseLanguages.setAll(isAll)

    fun toggleStore(store: ExtensionStore) = browsePreferences.toggleStore(store)

    fun toggleAdultOffers() = browsePreferences.showAdultOffers.getAndSet { !it }

    fun install(extension: Extension.Available) = track(
        extension.pkgName,
        allowed(extension.pkgName, extension.sources.map { it.id }) {
            extensionManager.installExtension(extension)
        },
    )

    fun update(extension: Extension.Installed) = update(listOf(extension))

    fun updateAll() = update(state.value.updates)

    private fun update(extensions: List<Extension.Installed>) {
        viewModelScope.launch(Dispatchers.IO) { updates.run(extensions) }
    }

    /** [install] once the app may, asking for that when it's needed; an error when it may not. */
    private fun allowed(pkgName: String, sources: List<Long>, install: () -> Flow<InstallStep>) = flow {
        emit(InstallStep.Pending)
        val isAllowed = installPermission.await(sources)
        refused.update { if (isAllowed) it - pkgName else it + pkgName }
        if (isAllowed) emitAll(install()) else emit(InstallStep.Error)
    }

    fun cancel(extension: Extension) {
        extensionManager.cancelInstallUpdateExtension(extension)
        steps.update { it - extension.pkgName }
    }

    fun uninstall(extension: Extension.Installed) = extensionManager.uninstallExtension(extension)

    fun trust(extension: Extension.NotLoaded) = extensionManager.trust(extension)

    private fun track(pkgName: String, flow: Flow<InstallStep>) {
        viewModelScope.launch(Dispatchers.IO) {
            flow
                .onEach { step -> steps.update { it + (pkgName to step) } }
                .takeWhile { it != InstallStep.Installed }
                .onCompletion { steps.update { it - pkgName } }
                .collect {}
        }
    }

    private class Extensions(
        val loaded: List<Extension.Loaded>,
        val installed: List<Extension.Installed>,
        val available: List<Extension.Available>,
        val stores: List<ExtensionStore>,
        val remembered: Map<String, Set<Long>>,
    )

    private class Settings(
        val languages: BrowseLanguages.Read,
        val hiddenSources: Set<Long>,
        val pinnedIds: Set<Long>,
        val pinOrder: List<Long>,
        val hiddenStores: Set<String>,
        val contentWarnings: Set<ContentWarning>,
        val showAdultOffers: Boolean,
    )
}

@Immutable
internal data class BrowseHomeState(
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    /** Whether there is a source to search, which an extension that is disabled hasn't ([MissingSources.hasSources]). */
    val hasSources: Boolean = false,
    /** Every installed source, any language, the Local source included. */
    val sources: List<Source> = emptyList(),
    /** Source id to its extension's package and name. */
    val extensionOf: Map<Long, Pair<String, String>> = emptyMap(),
    /** The languages' order: of the chips, the lists and a row's codes. */
    val languageOrder: List<String> = emptyList(),
    /** Each source's row, every language and the hidden ones included. */
    val entryOf: Map<Long, SourceEntry> = emptyMap(),
    val loaded: Map<String, Extension.Loaded> = emptyMap(),
    /** The loaded extensions without sources of their own. */
    val sourceless: List<SourceEntry.NoSources> = emptyList(),
    val installed: List<Extension.Installed> = emptyList(),
    val installedPackages: Set<String> = emptySet(),
    val available: List<Extension.Available> = emptyList(),
    /** The stores' extensions to offer, any language: not installed and allowed; what search looks through. */
    val allOffers: List<Extension.Available> = emptyList(),
    /** [allOffers] from the shown stores. */
    val offers: List<Extension.Available> = emptyList(),
    /** [offers] as Get sources lists them: the 18+ ones only with its chip on. */
    val browsableOffers: List<Extension.Available> = emptyList(),
    /** Whether [offers] has 18+ extensions, which is when Get sources shows its chip. */
    val hasAdultOffers: Boolean = false,
    val stores: List<ExtensionStore> = emptyList(),
    val enabledLanguages: Set<String> = emptySet(),
    /** Those chosen before All languages, null while it's off. */
    val languagesBefore: Set<String>? = null,
    val hiddenSources: Set<Long> = emptySet(),
    /** In the user's pin order. */
    val pinned: List<Source> = emptyList(),
    val hiddenStores: Set<String> = emptySet(),
    /** Whether Get sources lists 18+ extensions. */
    val showAdultOffers: Boolean = false,
    /** Library series per source id, from [libraryCounts]. */
    val inLibrary: Map<Long, Int?> = emptyMap(),
    /** The source ids of each extension seen loaded, by package. */
    val remembered: Map<String, Set<Long>> = emptyMap(),
    val steps: Map<String, InstallStep> = emptyMap(),
    /** Packages updating without the user. */
    val autoUpdating: Set<String> = emptySet(),
    /** Packages with an update that will need nothing from the user. */
    val updatingThemselves: Set<String> = emptySet(),
    /** Packages Android doesn't let the app install. */
    val refused: Set<String> = emptySet(),
    /** The chip picked, for what the list shows; one that went away picks nothing ([selected]). */
    val chosen: String? = null,
) {
    /** Works out here what the lazy ones below hold, which grows with the extensions: the screen only reads them. */
    fun workOut() {
        val _ = listOf(languageWords, offeredLanguages, entries, disabled, list)
    }

    /** [chosen] while its chip is there. */
    val selected: String? by lazy {
        chosen?.takeIf { if (it == UPDATES) updates.isNotEmpty() else it in languageWords }
    }

    internal val list: BrowseList by lazy { BrowseList.of(this) }

    val isAllLanguages: Boolean get() = languagesBefore != null

    /** The languages with a word over the list. */
    internal val languageWords: List<String> by lazy {
        if (languagesBefore == null) return@lazy languageOrder
        val groups = groupSources(sources, extensionOf, enabledLanguages, hiddenSources, null, languageOrder)
        languageWords(languageOrder, languagesBefore, groups, sources)
    }

    /** The language of each source, installed or in the stores. */
    internal val offeredLanguages: List<String> by lazy {
        (sources.map { it.lang } + available.filter { it.pkgName !in installedPackages }.flatMap { it.languages })
            .filter { it.isNotEmpty() && it != OTHER }
    }

    /** Every installed source's row once and each extension without sources, for search. */
    internal val entries: List<SourceEntry> by lazy {
        entryOf.values.distinctBy { it.key } + sourceless
    }

    /** The names search matches [entry] by: its own, its sources' and its extension's. */
    fun searchNames(entry: SourceEntry): List<String> =
        (listOf(entry.name) + entry.sources.map { it.name } + entry.sources.mapNotNull { extensionOf[it.id]?.second })
            .distinct()

    fun step(pkgName: String?): InstallStep = when {
        pkgName == null -> InstallStep.Idle
        pkgName in autoUpdating -> steps[pkgName] ?: InstallStep.Installing
        else -> steps[pkgName] ?: InstallStep.Idle
    }

    /** Whether [extension] has an update that isn't being installed. */
    fun needsUpdate(extension: Extension.Installed?): Boolean =
        extension != null && extension.hasUpdate && step(extension.pkgName).isCompleted()

    /** The extensions whose update is up to the user, by name, also while it runs. */
    internal val updates: List<Extension.Installed> by lazy {
        installed
            .filter { it.hasUpdate && it.pkgName !in autoUpdating }
            .filter { it.pkgName !in updatingThemselves || it.pkgName in steps }
            .distinctBy { it.pkgName }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }

    /** The source ids of [extension]: its sources when loaded, else those seen while it loaded (null: never seen). */
    fun sourceIds(extension: Extension.Installed): Set<Long>? = when (extension) {
        is Extension.Loaded -> extension.sources.mapTo(HashSet()) { it.id }
        is Extension.NotLoaded -> remembered[extension.pkgName]
    }

    /** The library series of [ids]; null when a locked view hides the only ones, which must not pass for none. */
    fun inLibrary(ids: Collection<Long>): Int? = ids.sumOf { inLibrary[it] ?: 0 }
        .takeIf { shown -> shown > 0 || ids.none { it in inLibrary && inLibrary[it] == null } }

    /** Disabled extensions, for the chip, search and their sheet. */
    internal val disabled: List<DisabledItem> by lazy {
        disabledItems(installed) { extension -> sourceIds(extension)?.let(::inLibrary) }
    }
}
