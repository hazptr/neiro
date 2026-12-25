package neiro.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.icerock.moko.resources.StringResource
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.ui.browse.source.globalsearch.SearchItemResult
import eu.kanade.tachiyomi.ui.browse.source.globalsearch.SearchViewModel
import eu.kanade.tachiyomi.ui.browse.source.globalsearch.SourceFilter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import neiro.library.HiddenSeries
import tachiyomi.domain.history.interactor.GetHistory
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.interactor.NetworkToLocalManga
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.i18n.MR
import tachiyomi.source.local.isLocal

/**
 * Title results in Browse's search box: Mihon's global search over the first pinned sources in pin order, or with no
 * pins the sources of the five series read last, from Mihon's history; when they have nothing, every source ([searchedIn]).
 * Hidden sources and sources in languages not shown are left out.
 */
@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
class TitleSearchViewModel(
    sourcePreferences: SourcePreferences,
    private val sourceManager: SourceManager,
    extensionManager: ExtensionManager,
    networkToLocalManga: NetworkToLocalManga,
    getManga: GetManga,
    private val browsePreferences: BrowsePreferences,
    private val getHistory: GetHistory,
) : SearchViewModel(
    initialState = SearchViewModel.State(sourceFilter = SourceFilter.PinnedOnly),
    sourcePreferences = sourcePreferences,
    sourceManager = sourceManager,
    extensionManager = extensionManager,
    networkToLocalManga = networkToLocalManga,
    getManga = getManga,
    preferences = sourcePreferences,
) {

    private val sourcePrefs = sourcePreferences

    @Volatile
    private var order: List<Long> = emptyList()

    // The query and source set the current results are for
    private var searched: Pair<String, Any>? = null

    private val searchedInFlow = MutableStateFlow(SearchedIn.PINNED)
    private val searchedFlow = MutableStateFlow<String?>(null)

    /** The sources the results come from. */
    val searchedIn: StateFlow<SearchedIn> = searchedInFlow.asStateFlow()

    /** The query the results are for, trimmed; null before a search. */
    val searchedQuery: StateFlow<String?> = searchedFlow.asStateFlow()

    override val sortComparator = { _: Map<Source, SearchItemResult> ->
        compareBy<Source> { order.indexOf(it.id) }
    }

    init {
        viewModelScope.launch {
            // Mihon's search keeps the answers it has when only the sources change
            state.collect {
                if (it.sourceFilter != SourceFilter.All && foundNothing(it.items.values)) {
                    setSourceFilter(SourceFilter.All)
                }
            }
        }
    }

    /** Drops results that aren't for [query] at once, before the debounced [searchTitles]; a blank one stops all. */
    fun onQueryChange(query: String) {
        if (searched?.first == query.trim()) return
        searched = null
        searchedFlow.value = null
        resetSearch()
    }

    /** Searches [query]; it runs again only when [query] or [sources] (what decides the sources) changes. */
    fun searchTitles(query: String, sources: Any) {
        val key = query.trim() to sources
        if (key.first.isEmpty() || key == searched) return
        searched = key
        searchedFlow.value = key.first
        resetSearch()
        updateSearchQuery(key.first)
        setSourceFilter(SourceFilter.PinnedOnly)
    }

    override suspend fun getEnabledSources(): List<Source> {
        val hidden = sourcePrefs.disabledSources.get()
        val languages = sourcePrefs.enabledLanguages.get()
        fun Source.searchable() = "$id" !in hidden && (lang in languages || isLocal())

        val pinned = sourcePrefs.pinnedSources.get().mapNotNullTo(HashSet()) { it.toLongOrNull() }
        val names = pinned.associateWith { sourceManager.get(it)?.name.orEmpty() }
        val pins = pinOrder(pinned, browsePreferences.pinOrder().first()) { names[it].orEmpty() }
            .mapNotNull { sourceManager.get(it) }
            .filter { it.searchable() }
            .take(MAX_PINNED)
        val first = pins.ifEmpty {
            HiddenSeries.history(getHistory.subscribe("")).first().map { it.coverData.sourceId }.distinct()
                .mapNotNull { sourceManager.get(it) }
                .filter { it.searchable() }
                .take(RECENT_SOURCES)
        }
        val searchesAll = first.isEmpty() || state.value.sourceFilter == SourceFilter.All
        searchedInFlow.value = when {
            searchesAll -> SearchedIn.ALL
            pins.isEmpty() -> SearchedIn.RECENT
            else -> SearchedIn.PINNED
        }
        val sources = if (searchesAll) {
            val others = sourceManager.getAll().filter { it.searchable() }.sortedBy { it.name.lowercase() }
            (first + others).distinctBy { it.id }
        } else {
            first
        }
        order = sources.map { it.id }
        return sources
    }

    enum class SearchedIn(val label: StringResource) {
        PINNED(MR.strings.neiro_browse_pinned_sources),
        RECENT(MR.strings.neiro_browse_recent_sources),
        ALL(MR.strings.neiro_browse_all_sources),
    }

    companion object {
        private const val MAX_PINNED = 10
        private const val RECENT_SOURCES = 5

        /** Whether the sources asked all answered and none has a title. Not when all failed: the others would too. */
        internal fun foundNothing(results: Collection<SearchItemResult>): Boolean =
            results.any { it is SearchItemResult.Success } &&
                results.all { it is SearchItemResult.Error || (it is SearchItemResult.Success && it.isEmpty) }
    }
}
