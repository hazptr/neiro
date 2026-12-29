package neiro.filters

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.ui.browse.source.browse.BrowseSourceViewModel
import eu.kanade.tachiyomi.ui.browse.source.browse.BrowseSourceViewModel.Listing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.source.model.StubSource
import kotlin.time.Duration.Companion.seconds
import eu.kanade.tachiyomi.source.model.Filter as SourceModelFilter

/**
 * Search, the filter sheet and saved filters for one source's browse screen. [BrowseSourceViewModel] owns it and its
 * screens call it for everything that searches or filters; it sets the listing, toolbar query, filters and dialog in
 * the view model's [browse] state, and keeps the rest in its own [state].
 */
@Stable
class BrowseFilters(
    private val sourceId: Long,
    private val scope: CoroutineScope,
    private val browse: MutableStateFlow<BrowseSourceViewModel.State>,
    private val store: SavedFiltersStore = SavedFiltersStore.instance,
) {
    val state: StateFlow<State>
        field = MutableStateFlow(State(browse.value.listing))

    private val loadedSource = CompletableDeferred<Source>()

    val filterSheet = FilterSheetState(Dispatchers.IO) { loadedSource.await().getFilterList() }

    private var filterJob: Job? = null

    private val writeMutex = Mutex()

    private val events = Channel<Event>(Channel.UNLIMITED)
    val eventFlow = events.receiveAsFlow()

    /**
     * The open sheet's snackbar host, as the screen's own are behind it.
     */
    internal val sheetSnackbarHost = mutableStateOf<SnackbarHostState?>(null)

    /**
     * [sheetSnackbarHost]'s, which is waited for while the filter sheet is only asked for: the screen's is behind it.
     */
    internal suspend fun openSheetHost(): SnackbarHostState? {
        if (browse.value.dialog != BrowseSourceViewModel.Dialog.Filter) return sheetSnackbarHost.value
        return withTimeoutOrNull(SHEET_WAIT) { snapshotFlow { sheetSnackbarHost.value }.filterNotNull().first() }
    }

    /**
     * Opens the saved filters sheet from the top bar's menu, null while the source has no filters.
     */
    val onManageClick: (() -> Unit)?
        get() = if (filterSheet.tree?.nodes?.isNotEmpty() == true) ::openManageSheet else null

    init {
        scope.launch {
            store.subscribe(sourceId).collect { savedSearches ->
                state.update { it.copy(savedSearches = savedSearches) }
                filterSheet.onSavedSearchesChanged(savedSearches)
            }
        }
        scope.launch {
            store.subscribeListingOrder(sourceId).collect { order ->
                state.update { it.copy(listingOrder = order) }
            }
        }
    }

    /**
     * Opens [source]: on Popular, or a search the screen opened with, starting from its default saved filters. Shows
     * the source once its filters are loaded.
     */
    fun start(source: Source) {
        loadedSource.complete(source)
        launchFilters {
            val listing = state.value.listing
            // Opening the source on Popular starts from its default filters, as does a search it opens with
            val default = if (listing != Listing.Latest && source !is StubSource) awaitDefault() else null
            val loaded = filterSheet.loadDefault(default, showBusy = false)
            if (loaded == null) events.send(Event.FiltersNotLoaded)
            val tree = loaded?.first
            val restored = loaded?.second == true
            val search = listing as? Listing.Search
            update {
                val withSource = it.copy(supportsLatest = source.supportsLatest)
                when {
                    tree == null -> withSource
                    search != null -> withSource.searching(SearchContent(search.query, tree.saved()), tree)
                    restored -> withSource.searching(SearchContent(default!!.query, tree.saved()), tree, default.id)
                    else -> withSource
                }
            }
            browse.update { it.copy(source = source, toolbarQuery = it.toolbarQuery ?: search?.query) }
            tree?.let(::showFilters)
            if (default != null && tree != null) recordRestore(default.id, restored)
            if (default != null && !restored) {
                val retry = if (search != null) DefaultRetry.Search(search.query) else DefaultRetry.Open
                events.send(Event.DefaultNotApplied(default, retry))
            }
        }
    }

    /**
     * Sets [transform]'s state, and the listing and toolbar query of the browse screen when the listing changed.
     */
    private fun update(transform: (State) -> State) {
        val before = state.value
        val after = transform(before)
        state.value = after
        if (after.listing !== before.listing) {
            browse.update { it.copy(listing = after.listing, toolbarQuery = (after.listing as? Listing.Search)?.query) }
        }
    }

    /**
     * Runs [block], which gets filter lists from the source, in place of any such work still running.
     */
    private fun launchFilters(block: suspend () -> Unit) {
        filterJob?.cancel()
        filterJob = scope.launch { block() }
    }

    /**
     * A fresh list from the source, or null after telling the user it failed.
     */
    private suspend fun loadFilters(showBusy: Boolean = true): FilterTree? {
        val tree = filterSheet.load(showBusy)
        if (tree == null) events.send(Event.FiltersNotLoaded)
        return tree
    }

    private fun showFilters(tree: FilterTree) {
        filterSheet.show(tree, state.value.applied?.filters.orEmpty())
        browse.update { it.copy(filters = tree.filters) }
    }

    /**
     * Searches with [query] and the filters of [tree], which the sheet then shows.
     *
     * @param savedId the saved filters searched with, if the search is theirs exactly.
     * @param withinId the saved filters the search was started from, which later searches stay within.
     */
    private fun searchWith(query: String?, tree: FilterTree, savedId: Long? = null, withinId: Long? = savedId) {
        val content = SearchContent(query, tree.saved())
        update { it.searching(content, tree, savedId, withinId) }
        showFilters(tree)
    }

    private fun State.searching(
        content: SearchContent,
        tree: FilterTree,
        savedId: Long? = null,
        withinId: Long? = savedId,
    ) = copy(
        listing = Listing.Search(content.query, tree.filters),
        applied = content,
        appliedSavedId = savedId,
        withinSavedId = withinId,
        loadedQuery = null,
    )

    /**
     * Puts the source's defaults into the sheet.
     */
    fun resetFilters() {
        launchFilters { loadFilters()?.let(::showFilters) }
    }

    /**
     * Searches with [savedSearch].
     */
    fun applySavedFilters(savedSearch: SavedSearch) {
        if (filterSheet.busy) return
        launchFilters {
            val tree = loadFilters() ?: return@launchFilters
            val unmatched = tree.restore(savedSearch.filters)
            recordRestore(savedSearch.id, unmatched == 0)
            searchWith(savedSearch.query, tree, savedSearch.id)
            if (unmatched > 0) events.send(Event.FiltersNotFound(savedSearch, unmatched))
        }
    }

    fun setListing(listing: Listing) {
        update { it.copy(listing = listing, applied = null, appliedSavedId = null, withinSavedId = null) }
        browse.update { it.copy(toolbarQuery = null) }
        resetFilters()
    }

    /**
     * Searches with [query], or the current query when null, within the saved filters the current search was started
     * from, else with the current search's filters, else from the source's default saved filters.
     */
    fun search(query: String? = null) {
        val listing = state.value.listing
        val newQuery = query ?: (listing as? Listing.Search)?.query
        val within = state.value.withinSavedSearch
        when {
            within != null -> launchFilters {
                val tree = loadFilters() ?: return@launchFilters
                recordRestore(within.id, tree.restore(within.filters) == 0)
                val content = SearchContent(newQuery, tree.saved())
                searchWith(newQuery, tree, savedId = within.id.takeIf { content.matches(within) }, withinId = within.id)
            }
            listing is Listing.Search -> searchWithCurrentFilters(listing, newQuery)
            else -> searchWithDefault(newQuery)
        }
    }

    private fun searchWithCurrentFilters(listing: Listing.Search, query: String?) {
        val tree = filterSheet.tree
        // The sheet changes the filters of a search it ran in place, so the search now runs with its values
        if (tree != null && tree.filters === listing.filters) {
            searchWith(query, tree)
        } else {
            update {
                it.copy(
                    listing = listing.copy(query = query),
                    applied = SearchContent(query, it.applied?.filters.orEmpty()),
                    appliedSavedId = null,
                )
            }
        }
    }

    fun searchGenre(genreName: String) {
        launchFilters {
            val default = awaitDefault()
            val (tree, restored) = loadDefault(default) ?: return@launchFilters
            val genreExists = selectGenre(tree.filters, genreName)
            tree.readFilters()
            searchWith(if (genreExists) null else genreName, tree)
            if (default != null && !restored) {
                events.send(Event.DefaultNotApplied(default, DefaultRetry.Genre(genreName)))
            }
        }
    }

    // As Mihon's own genre search picks the genre
    private fun selectGenre(filters: FilterList, genreName: String): Boolean {
        for (sourceFilter in filters) {
            if (sourceFilter is SourceModelFilter.Group<*>) {
                for (filter in sourceFilter.state) {
                    if (filter is SourceModelFilter<*> && filter.name.equals(genreName, true)) {
                        when (filter) {
                            is SourceModelFilter.TriState -> filter.state = 1
                            is SourceModelFilter.CheckBox -> filter.state = true
                            else -> {}
                        }
                        return true
                    }
                }
            } else if (sourceFilter is SourceModelFilter.Select<*>) {
                val index = sourceFilter.values.filterIsInstance<String>()
                    .indexOfFirst { it.equals(genreName, true) }

                if (index != -1) {
                    sourceFilter.state = index
                    return true
                }
            }
        }
        return false
    }

    /**
     * Searches with the sheet's filters.
     */
    fun applySheetFilters() {
        val tree = filterSheet.tree ?: return
        val query = state.value.sheetQuery
        searchWith(query, tree, filterSheet.selected?.id?.takeIf { !filterSheet.isModified(query) })
    }

    /**
     * Searches with [savedSearch], the source's default, only if it can be applied whole.
     */
    fun applyDefaultFilters(savedSearch: SavedSearch) {
        launchFilters {
            val (tree, restored) = loadDefault(savedSearch) ?: return@launchFilters
            if (!restored) {
                events.send(Event.DefaultNotApplied(savedSearch, DefaultRetry.Open))
                return@launchFilters
            }
            searchWith(savedSearch.query, tree, savedSearch.id)
        }
    }

    /**
     * Searches with [query] and the source's default filters, or its own defaults when the default doesn't apply.
     */
    fun searchWithDefault(query: String?) {
        launchFilters {
            val default = awaitDefault()
            val (tree, restored) = loadDefault(default) ?: return@launchFilters
            searchWith(query, tree)
            if (default != null && !restored) events.send(Event.DefaultNotApplied(default, DefaultRetry.Search(query)))
        }
    }

    private suspend fun awaitDefault(): SavedSearch? {
        return try {
            withContext(Dispatchers.IO) { store.getDefault(sourceId) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Failed to get the default saved filters" }
            null
        }
    }

    private suspend fun loadDefault(default: SavedSearch?): Pair<FilterTree, Boolean>? {
        val loaded = filterSheet.loadDefault(default)
        if (loaded == null) events.send(Event.FiltersNotLoaded)
        if (loaded != null && default != null) recordRestore(default.id, loaded.second)
        return loaded
    }

    private fun recordRestore(id: Long, complete: Boolean) {
        state.update { it.withRestore(id, complete) }
    }

    /**
     * Opens the sheet on the current search's own filters to refine them, or on the source's defaults to make new ones
     * when the current search comes from saved filters or there's none.
     */
    fun openFilters() {
        val current = state.value
        if (current.listing !is Listing.Search || current.activeSavedSearch != null) {
            openNewFilter()
            return
        }
        val wasEditing = filterSheet.selected != null
        filterSheet.select(null)
        state.update { it.copy(loadedQuery = null) }
        if (!wasEditing) {
            openFilterSheet()
            return
        }
        // The sheet still holds the saved filters it last edited
        launchFilters {
            val tree = loadFilters() ?: return@launchFilters
            val unmatched = tree.restore(current.applied?.filters.orEmpty())
            showFilters(tree)
            setDialog(BrowseSourceViewModel.Dialog.Filter)
            if (unmatched > 0) events.send(Event.SearchNotRestored)
        }
    }

    private fun openNewFilter() {
        launchFilters {
            val tree = loadFilters() ?: return@launchFilters
            filterSheet.select(null)
            state.update { it.copy(loadedQuery = null) }
            showFilters(tree)
            setDialog(BrowseSourceViewModel.Dialog.Filter)
        }
    }

    /**
     * Opens the sheet on [savedSearch], to change it.
     */
    fun openEditFilter(savedSearch: SavedSearch) {
        setDialog(null)
        launchFilters {
            val tree = loadFilters() ?: return@launchFilters
            val unmatched = tree.restore(savedSearch.filters)
            recordRestore(savedSearch.id, unmatched == 0)
            filterSheet.select(savedSearch)
            state.update { it.copy(loadedQuery = LoadedQuery(savedSearch.query)) }
            showFilters(tree)
            setDialog(BrowseSourceViewModel.Dialog.Filter)
            if (unmatched > 0) events.send(Event.FiltersNotFound(savedSearch, unmatched))
        }
    }

    /**
     * Opens the sheet on what it last showed, with a fresh list from the source that keeps what the user set.
     */
    fun openFilterSheet() {
        setDialog(BrowseSourceViewModel.Dialog.Filter)
        // A load already running brings a fresh list anyway
        if (filterJob?.isActive == true) return
        launchFilters {
            val tree = loadFilters(showBusy = false) ?: return@launchFilters
            // Keeps what the user set, now on a list that may have gained the filters the source fetched since
            filterSheet.tree?.let { tree.restore(it.saved()) }
            showFilters(tree)
        }
    }

    /**
     * Shows the sheet that reorders, renames, hides and deletes saved filters, closing any other dialog.
     */
    fun openManageSheet() {
        setDialog(null)
        state.update { it.copy(managing = true) }
    }

    fun closeDialog() {
        setDialog(null)
    }

    private fun setDialog(dialog: BrowseSourceViewModel.Dialog?) {
        state.update { it.copy(managing = false) }
        browse.update { it.copy(dialog = dialog) }
    }

    /**
     * Saves the sheet, and [name], into the saved filters being edited. When those are what is shown, the listing is
     * searched again with what was saved.
     */
    fun saveToSelected(name: String, onResult: (SaveResult) -> Unit) {
        val selected = filterSheet.selected ?: return
        val tree = filterSheet.tree ?: return
        val content = SearchContent(state.value.sheetQuery, tree.saved())
        launchWrite(
            failure = Event.SaveFailed,
            write = { store.update(sourceId, selected.id, name, content.query, content.filters) },
            onWritten = { saved ->
                if (saved) {
                    recordRestore(selected.id, complete = true)
                    rerunIfShown(selected.id, content, tree)
                    events.trySend(Event.Saved(name))
                }
                onResult(if (saved) SaveResult.Saved else SaveResult.NameTaken)
            },
            onFailed = { onResult(SaveResult.Failed) },
        )
    }

    /**
     * Searches again with the saved filters [id], just saved as [content], when the current search is theirs or was
     * started from them, else takes them as what is shown if it is.
     */
    private fun rerunIfShown(id: Long, content: SearchContent, tree: FilterTree) {
        val current = state.value
        when (id) {
            current.appliedSavedId -> searchWith(content.query, tree, id)
            current.withinSavedId -> {
                val query = (current.listing as? Listing.Search)?.query
                val exact = SearchContent(query, content.filters).query == content.query
                searchWith(query, tree, savedId = id.takeIf { exact }, withinId = id)
            }
            else -> {
                markAppliedIfShown(tree, id)
                return
            }
        }
        // The sheet goes on editing them
        state.update { it.copy(loadedQuery = current.loadedQuery) }
    }

    /**
     * Saves the sheet as new saved filters named [name], which the sheet then edits.
     */
    fun saveAsNew(name: String, onResult: (SaveResult) -> Unit) {
        insert(nameFor = { name.takeIf { _ -> it == 1 } }, onSaved = {}, onResult = onResult)
    }

    /**
     * Saves a copy of the saved filters being edited, with the sheet's values, which the sheet then edits.
     *
     * @param nameFor the copy's name for the given attempt, counting from 1, trying the next while one is taken.
     */
    fun duplicateSelected(nameFor: (attempt: Int) -> String, onResult: (SaveResult) -> Unit) {
        val original = filterSheet.selected ?: return
        insert(nameFor = nameFor, onSaved = { events.trySend(Event.Duplicated(original.name)) }, onResult = onResult)
    }

    /**
     * @param nameFor the name for the given attempt, counting from 1, null when there's no other to try.
     */
    private fun insert(nameFor: (attempt: Int) -> String?, onSaved: () -> Unit, onResult: (SaveResult) -> Unit) {
        val tree = filterSheet.tree ?: return
        val content = SearchContent(state.value.sheetQuery, tree.saved())
        launchWrite(
            failure = Event.SaveFailed,
            write = {
                generateSequence(1) { it + 1 }
                    .map { nameFor(it) }
                    .takeWhile { it != null }
                    .firstNotNullOfOrNull { name ->
                        store.insert(sourceId, name!!, content.query, content.filters)?.let { it to name }
                    }
            },
            onWritten = { inserted ->
                if (inserted != null) {
                    val (id, name) = inserted
                    recordRestore(id, complete = true)
                    filterSheet.select(
                        SavedSearch(id, sourceId, name, content.query, content.filters, isDefault = false),
                    )
                    state.update { it.copy(loadedQuery = LoadedQuery(content.query)) }
                    markAppliedIfShown(tree, id)
                    onSaved()
                }
                onResult(if (inserted != null) SaveResult.Saved else SaveResult.NameTaken)
            },
            onFailed = { onResult(SaveResult.Failed) },
        )
    }

    fun renameSavedFilters(savedSearch: SavedSearch, name: String, onResult: (SaveResult) -> Unit) {
        launchWrite(
            failure = Event.UpdateFailed,
            write = { store.rename(sourceId, savedSearch.id, name) },
            onWritten = { renamed -> onResult(if (renamed) SaveResult.Saved else SaveResult.NameTaken) },
            onFailed = { onResult(SaveResult.Failed) },
        )
    }

    fun setDefaultFilters(savedSearch: SavedSearch?) {
        launchWrite(Event.UpdateFailed, write = { store.setDefault(sourceId, savedSearch?.id) })
    }

    /**
     * Puts Popular, Latest and the saved filters in the order of [listings].
     */
    fun reorderListings(listings: List<BrowseListing>) {
        val (sortOrders, listingOrder) = listingOrders(listings, state.value.listingOrder)
        launchWrite(Event.UpdateFailed, write = { store.reorder(sourceId, sortOrders, listingOrder) })
    }

    fun setSavedFiltersHidden(savedSearch: SavedSearch, hidden: Boolean) {
        launchWrite(Event.UpdateFailed, write = { store.setHidden(sourceId, savedSearch.id, hidden) })
    }

    fun deleteSavedFilters(savedSearch: SavedSearch) {
        val before = state.value
        state.update {
            it.copy(
                appliedSavedId = it.appliedSavedId.takeIf { id -> id != savedSearch.id },
                withinSavedId = it.withinSavedId.takeIf { id -> id != savedSearch.id },
            )
        }
        launchWrite(
            failure = Event.UpdateFailed,
            write = { store.delete(sourceId, savedSearch.id) },
            onWritten = {
                events.trySend(
                    Event.Deleted(
                        savedSearch = savedSearch,
                        wasApplied = before.appliedSavedId == savedSearch.id,
                        wasWithin = before.withinSavedId == savedSearch.id,
                        listing = before.listing,
                    ),
                )
            },
        )
    }

    /**
     * Puts back the saved filters [deleted], and what was shown with them as long as nothing else has been since.
     *
     * @param alternativeName their name for the given attempt, counting from 1, when their own was taken meanwhile.
     */
    fun undoDelete(deleted: Event.Deleted, alternativeName: (attempt: Int) -> String) {
        launchWrite(
            failure = Event.UpdateFailed,
            write = { store.undelete(deleted.savedSearch, alternativeName) },
            onWritten = {
                state.update {
                    if (it.listing !== deleted.listing) return@update it
                    val id = deleted.savedSearch.id
                    it.copy(
                        appliedSavedId = if (deleted.wasApplied) id else it.appliedSavedId,
                        withinSavedId = if (deleted.wasWithin) id else it.withinSavedId,
                    )
                }
            },
        )
    }

    /**
     * Takes the saved filters [id] as what is shown, when the sheet's filters, now saved into them, are.
     */
    private fun markAppliedIfShown(tree: FilterTree, id: Long) {
        if (!tree.isUnapplied && !state.value.filterAlwaysChanges) {
            state.update { it.copy(appliedSavedId = id, withinSavedId = id) }
        }
    }

    /**
     * Runs [write] after the writes before it, so they are stored in the order the user made them.
     */
    private fun <T> launchWrite(
        failure: Event,
        write: suspend () -> T,
        onWritten: (T) -> Unit = {},
        onFailed: () -> Unit = {},
    ) {
        scope.launch {
            try {
                onWritten(writeMutex.withLock { withContext(Dispatchers.IO) { write() } })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e) { "Failed to change saved filters" }
                events.send(failure)
                onFailed()
            }
        }
    }

    /**
     * A query, null when blank, and filters that differ from the source's defaults.
     */
    @Immutable
    class SearchContent(query: String?, val filters: List<SavedFilter>) {
        val query = query?.takeIf { it.isNotBlank() }

        fun matches(savedSearch: SavedSearch): Boolean {
            return query == savedSearch.query?.takeIf { it.isNotBlank() } &&
                SavedFilters.sameValues(filters, savedSearch.filters)
        }
    }

    enum class SaveResult { Saved, NameTaken, Failed }

    /**
     * The query of the saved filters being edited in the sheet, which filtering searches with.
     */
    @Immutable
    data class LoadedQuery(val query: String?)

    /**
     * A search that couldn't start from the source's default saved filters.
     */
    sealed interface DefaultRetry {
        /**
         * The default's own search, opening the source.
         */
        data object Open : DefaultRetry
        data class Search(val query: String?) : DefaultRetry
        data class Genre(val name: String) : DefaultRetry
    }

    sealed interface Event {
        /**
         * @property retry what to try again with [savedSearch]'s filters.
         */
        data class DefaultNotApplied(val savedSearch: SavedSearch, val retry: DefaultRetry) : Event
        data class FiltersNotFound(val savedSearch: SavedSearch, val count: Int) : Event

        /** The sheet couldn't take over all filters of the current search. */
        data object SearchNotRestored : Event
        data class Saved(val name: String) : Event
        data class Duplicated(val name: String) : Event

        /**
         * @property wasApplied whether the current search was [savedSearch]'s.
         * @property wasWithin whether the current search was started from [savedSearch].
         * @property listing the listing shown when [savedSearch] was deleted.
         */
        data class Deleted(
            val savedSearch: SavedSearch,
            val wasApplied: Boolean,
            val wasWithin: Boolean,
            val listing: Listing,
        ) : Event
        data object FiltersNotLoaded : Event
        data object SaveFailed : Event
        data object UpdateFailed : Event
    }

    /**
     * @property listing what the browse screen lists, as in [BrowseSourceViewModel.State.listing].
     * @property applied what the current search ran with, null on Popular and Latest.
     * @property appliedSavedId the saved filters the current search ran with exactly.
     * @property withinSavedId the saved filters the current search was started from, which searches with another query
     * stay within.
     * @property partlyRestoredIds the saved filters whose last restore left some of their filters out.
     * @property managing whether the saved filters sheet is open.
     */
    @Immutable
    data class State(
        val listing: Listing,
        val supportsLatest: Boolean = false,
        val applied: SearchContent? = null,
        val appliedSavedId: Long? = null,
        val withinSavedId: Long? = null,
        val loadedQuery: LoadedQuery? = null,
        val partlyRestoredIds: Set<Long> = emptySet(),
        val savedSearches: List<SavedSearch> = emptyList(),
        val listingOrder: ListingOrder = ListingOrder.DEFAULT,
        val managing: Boolean = false,
    ) {
        /**
         * The query the sheet's filters are applied with.
         */
        val sheetQuery: String?
            get() = if (loadedQuery != null) loadedQuery.query else (listing as? Listing.Search)?.query

        /**
         * Whether filtering changes what is shown whatever the sheet's filters are.
         */
        val filterAlwaysChanges: Boolean
            get() = listing !is Listing.Search || sheetQuery?.takeIf { it.isNotBlank() } != applied?.query

        /**
         * Takes in a restore of the saved filters [id], which leaves them marked as partly restored unless [complete].
         */
        fun withRestore(id: Long, complete: Boolean) = copy(
            partlyRestoredIds = if (complete) partlyRestoredIds - id else partlyRestoredIds + id,
        )

        val withinSavedSearch: SavedSearch?
            get() = withinSavedId?.let { id -> savedSearches.find { it.id == id } }

        /**
         * The saved filters searched with, or for a search started otherwise, the saved filters matching it.
         */
        val activeSavedSearch: SavedSearch?
            get() = if (appliedSavedId != null) {
                savedSearches.find { it.id == appliedSavedId }
            } else {
                applied?.let { applied -> savedSearches.find { applied.matches(it) } }
            }

        /**
         * Popular, Latest and the saved filters in the user's order.
         */
        val listings: List<BrowseListing>
            get() = browseListings(savedSearches, listingOrder, supportsLatest)

        /**
         * The listings with a chip: all but hidden saved filters, unless they are active.
         */
        val chipListings: List<BrowseListing>
            get() {
                val active = activeSavedSearch
                return listings.filter {
                    it !is BrowseListing.Saved || !it.savedSearch.hidden ||
                        it.savedSearch.id == active?.id
                }
            }
    }

    private companion object {
        /** By then the sheet is there, or closed again. */
        val SHEET_WAIT = 1.seconds
    }
}
