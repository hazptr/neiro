package neiro.related

import android.content.res.Configuration
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.produceState
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metrox.viewmodel.ManualViewModelAssistedFactory
import dev.zacsweers.metrox.viewmodel.ManualViewModelAssistedFactoryKey
import eu.kanade.domain.manga.interactor.UpdateManga
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.domain.track.interactor.AddTracks
import eu.kanade.tachiyomi.data.cache.CoverCache
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.util.removeCovers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import logcat.LogPriority
import mihon.core.metro.AppCoroutineScope
import tachiyomi.core.common.preference.CheckboxState
import tachiyomi.core.common.preference.mapAsCheckboxState
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.category.interactor.SetMangaCategories
import tachiyomi.domain.category.model.Category
import tachiyomi.domain.chapter.interactor.SetMangaDefaultChapterFlags
import tachiyomi.domain.library.model.LibraryDisplayMode
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.interactor.GetDuplicateLibraryManga
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaUpdate
import tachiyomi.domain.manga.model.MangaWithChapterCount
import tachiyomi.domain.source.model.StubSource
import kotlin.time.Clock

/**
 * The "More like this" sheet of one series screen, shared by the row and the overflow entry that open it. Each chip
 * loads only when it's first selected, from [RelatedTitlesStore]: what it stored, or else the source's list or one
 * search of a keyword's first page. Refresh fetches the chips shown again, and the chips follow the store as other
 * screens change it. Long-press adds to or removes from the library as Browse does.
 */
@AssistedInject
class RelatedTitlesSheetViewModel(
    @Assisted private val mangaId: Long,
    @AppCoroutineScope private val appScope: CoroutineScope,
    private val store: RelatedTitlesStore,
    private val getManga: GetManga,
    private val sourcePreferences: SourcePreferences,
    private val libraryPreferences: LibraryPreferences,
    private val coverCache: CoverCache,
    private val getDuplicateLibraryManga: GetDuplicateLibraryManga,
    private val getCategories: GetCategories,
    private val setMangaCategories: SetMangaCategories,
    private val setMangaDefaultChapterFlags: SetMangaDefaultChapterFlags,
    private val updateManga: UpdateManga,
    private val addTracks: AddTracks,
) : ViewModel() {

    @AssistedFactory
    @ManualViewModelAssistedFactoryKey
    @ContributesIntoMap(AppScope::class)
    interface Factory : ManualViewModelAssistedFactory {
        fun create(mangaId: Long): RelatedTitlesSheetViewModel
    }

    private val mutableState = MutableStateFlow(State())
    val state: StateFlow<State> = mutableState.asStateFlow()

    private var manga: Manga? = null
    private var source: Source? = null
    private var refreshSeries: (() -> Unit)? = null

    init {
        viewModelScope.launch(Dispatchers.IO) {
            store.changes(mangaId).collect { reread() }
        }
    }

    /**
     * The series and source the screen shows; the sheet's chips come from them. [refreshSeries] refreshes the series,
     * the only way to a new list for sources that give it only with an update.
     */
    fun bind(manga: Manga, source: Source, refreshSeries: (() -> Unit)?) {
        if (manga.id != mangaId) return
        this.manga = manga
        this.source = source
        this.refreshSeries = refreshSeries
        val sourceRefreshable = refreshSeries != null || store.refreshesSourceList(source)
        mutableState.update { it.copy(sourceRefreshable = sourceRefreshable) }
    }

    fun open() {
        val manga = manga ?: return
        val source = source ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val capabilities = RelatedTitlesSupport.capabilities(source)
            val keywords = if (capabilities.bySearch) RelatedTitlesSupport.keywords(manga.title) else emptyList()
            // A missing extension can't search, which says nothing about the searches it made
            if (source !is StubSource) store.retainKeywords(mangaId, keywords)
            val stored = store.stored(mangaId)
            val chips = buildList {
                // A list stored from an earlier update counts; one the source answered empty stays only when it's the
                // sole chip, to refresh from
                if ((capabilities.fromSource || stored != null) && (stored?.isEmpty() != true || keywords.isEmpty())) {
                    add(Chip.Source)
                }
                keywords.forEach { add(Chip.Keyword(it)) }
            }
            if (chips.isEmpty()) return@launch
            mutableState.update {
                it.copy(
                    open = true,
                    sourceName = source.name,
                    canRefresh = source !is StubSource,
                    chips = chips,
                    selected = it.selected?.takeIf { selected -> selected in chips } ?: chips.first(),
                    // Read again from the store, which the series screen's refresh may have changed meanwhile
                    results = it.results.filterValues { result -> result is Result.Loading },
                )
            }
            load(mutableState.value.selected!!)
        }
    }

    fun close() {
        mutableState.update { it.copy(open = false, dialog = null) }
    }

    fun select(chip: Chip) {
        mutableState.update { it.copy(selected = chip) }
        load(chip)
    }

    fun retry() {
        val chip = state.value.selected ?: return
        if (state.value.results[chip] is Result.Error) load(chip, retry = true)
    }

    /** The stored titles of [chip], or the source's when nothing is stored yet. */
    private fun load(chip: Chip, retry: Boolean = false) {
        val manga = manga ?: return
        val source = source ?: return
        val current = state.value.results[chip]
        if (current is Result.Success || current is Result.Loading || (!retry && current is Result.Error)) return
        setResult(chip, Result.Loading)
        // Not cancelled by switching chips: the answer is stored for the next time
        viewModelScope.launch(Dispatchers.IO) {
            val stored = if (retry) null else store.stored(mangaId, chip.keyword)
            setResult(
                chip,
                stored?.let { Result.Success(it) }
                    ?: fetch(chip, source, stored = null) { store.fetchIfMissing(source, manga, chip.keyword) },
            )
        }
    }

    /**
     * Fetches every chip already shown again from the source, one at a time, the selected one first; chips still
     * loading are left to finish. The source's list of a source that gives it only with an update comes from a refresh
     * of the series, which the store hands over when it ends.
     */
    fun refresh() {
        val manga = manga ?: return
        val source = source ?: return
        val state = state.value
        if (!state.canRefresh || state.refreshingChips.isNotEmpty()) return
        val shown = (listOfNotNull(state.selected) + state.chips.filter { it != state.selected })
            .filter { chip -> state.canRefresh(chip) }
            .filter { chip -> state.results[chip].let { it != null && it !is Result.Loading } }
        // The same as the series' pull to refresh, whose fill the store hands over when it ends
        val bySeries = Chip.Source in shown && !store.refreshesSourceList(source)
        if (bySeries) refreshSeries?.invoke()
        val chips = shown.filterNot { bySeries && it == Chip.Source }
        if (chips.isEmpty()) return
        mutableState.update { it.copy(refreshingChips = chips.toSet()) }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                chips.forEach { chip ->
                    val stored = (mutableState.value.results[chip] as? Result.Success)?.titles
                    setResult(chip, fetch(chip, source, stored) { store.refresh(source, manga, chip.keyword) })
                    mutableState.update { it.copy(refreshingChips = it.refreshingChips - chip) }
                }
            } finally {
                mutableState.update { it.copy(refreshingChips = emptySet()) }
            }
        }
    }

    /**
     * Reads the chips that hold an answer and aren't being refreshed again, after the store changed. A chip whose
     * section is gone loads again, so ids shown before never open what they name now.
     */
    private suspend fun reread() {
        val state = state.value
        state.results
            .filter { (chip, result) -> result !is Result.Loading && chip !in state.refreshingChips }
            .forEach { (chip, result) ->
                val stored = try {
                    store.stored(mangaId, chip.keyword)
                } catch (e: Throwable) {
                    currentCoroutineContext().ensureActive()
                    logcat(LogPriority.WARN, e) { "Couldn't read the stored related titles" }
                    return@forEach
                }
                if ((result as? Result.Success)?.titles == stored) return@forEach
                var dropped = false
                mutableState.update { current ->
                    current.reread(chip, seen = result, stored = stored).also { dropped = it.results[chip] == null }
                }
                if (dropped && mutableState.value.let { it.open && it.selected == chip }) load(chip)
            }
    }

    /** [chip]'s titles from [request]; on failure [stored] with the error, if there is one. */
    private suspend fun fetch(
        chip: Chip,
        source: Source,
        stored: List<Manga>?,
        request: suspend () -> List<Manga>?,
    ): Result = fetchResult(stored, request).also { result ->
        val error = (result as? Result.Error)?.throwable ?: (result as? Result.Success)?.error
        if (error != null) logcat(LogPriority.WARN, error) { "Related titles failed for ${source.name} ($chip)" }
    }

    private fun setResult(chip: Chip, result: Result) {
        mutableState.update { it.copy(results = it.results + (chip to result)) }
    }

    /** The id of the entry holding [title] now; null when the screen went away meanwhile. */
    suspend fun entryId(title: Manga): Long? = try {
        withContext(Dispatchers.IO) { store.entry(title).id }
    } catch (e: Throwable) {
        currentCoroutineContext().ensureActive()
        logcat(LogPriority.WARN, e) { "Couldn't open a related title" }
        null
    }

    /** The title as the library has it once it's an entry there, else as the source gave it. */
    @Composable
    fun observe(initial: Manga): androidx.compose.runtime.State<Manga> {
        return produceState(initialValue = initial, initial.url, initial.source) {
            getManga.subscribe(initial.url, initial.source).filterNotNull()
                .collect { value = it }
        }
    }

    /** Browse's long-press: remove a library entry after asking, warn of duplicates, or add (maybe asking where). */
    suspend fun onLongClick(title: Manga) {
        // As it is now, by source and url: the shown id may name another title since
        val manga = store.entry(title)
        val duplicates = getDuplicateLibraryManga(manga)
        when {
            manga.favorite -> setDialog(Dialog.RemoveManga(manga))
            duplicates.isNotEmpty() -> setDialog(Dialog.AddDuplicateManga(manga, duplicates))
            else -> addFavorite(manga)
        }
    }

    fun getColumns(orientation: Int): GridCells {
        val columns = if (orientation == Configuration.ORIENTATION_LANDSCAPE) {
            libraryPreferences.landscapeColumns
        } else {
            libraryPreferences.portraitColumns
        }.get()
        return if (columns == 0) GridCells.Adaptive(128.dp) else GridCells.Fixed(columns)
    }

    /** Browse's comfortable grid when that's its mode, its compact grid for the rest. */
    val comfortable: Boolean
        get() = sourcePreferences.sourceDisplayMode.get() == LibraryDisplayMode.ComfortableGrid

    fun setDialog(dialog: Dialog?) {
        mutableState.update { it.copy(dialog = dialog) }
    }

    fun changeMangaFavorite(manga: Manga) {
        appScope.launch {
            val update = if (manga.favorite) {
                manga.removeCovers(coverCache)
                MangaUpdate(manga.id) { favoriteAt = null }
            } else {
                setMangaDefaultChapterFlags.await(manga)
                addTracks.bindEnhancedTrackers(manga, source ?: return@launch)
                MangaUpdate(manga.id) { favoriteAt = Clock.System.now() }
            }
            updateManga.await(update)
        }
    }

    fun addFavorite(manga: Manga) {
        viewModelScope.launch {
            val categories = getCategories.subscribe().firstOrNull()?.filterNot { it.isSystemCategory }.orEmpty()
            val defaultCategoryId = libraryPreferences.defaultCategory.get()
            val defaultCategory = categories.find { it.id == defaultCategoryId.toLong() }
            when {
                defaultCategory != null -> {
                    moveMangaToCategories(manga, listOf(defaultCategory.id).filter { it != 0L })
                    changeMangaFavorite(manga)
                }
                defaultCategoryId == 0 || categories.isEmpty() -> {
                    moveMangaToCategories(manga, emptyList())
                    changeMangaFavorite(manga)
                }
                else -> {
                    val preselectedIds = getCategories.await(manga.id).map { it.id }
                    setDialog(
                        Dialog.ChangeMangaCategory(manga, categories.mapAsCheckboxState { it.id in preselectedIds }),
                    )
                }
            }
        }
    }

    fun moveMangaToCategories(manga: Manga, categoryIds: List<Long>) {
        viewModelScope.launch(Dispatchers.IO) {
            setMangaCategories.await(mangaId = manga.id, categoryIds = categoryIds)
        }
    }

    @Immutable
    data class State(
        val open: Boolean = false,
        val sourceName: String = "",
        val chips: List<Chip> = emptyList(),
        val selected: Chip? = null,
        val results: Map<Chip, Result> = emptyMap(),
        /** False for a series whose extension isn't installed. */
        val canRefresh: Boolean = false,
        val refreshingChips: Set<Chip> = emptySet(),
        /** False when the source's list comes only with an update and the series can't be refreshed from here. */
        val sourceRefreshable: Boolean = false,
        val dialog: Dialog? = null,
    ) {
        fun canRefresh(chip: Chip?): Boolean = canRefresh && chip != null && (chip != Chip.Source || sourceRefreshable)

        /**
         * [chip] after a read of the store found [stored], if it still holds the [seen] answer and isn't being
         * refreshed: a newer answer or a refresh begun while the store was read wins. Nothing stored drops the answer.
         */
        internal fun reread(chip: Chip, seen: Result, stored: List<Manga>?): State = when {
            chip in refreshingChips || results[chip] !== seen -> this
            stored == null -> copy(results = results - chip)
            else -> copy(results = results + (chip to Result.Success(stored)))
        }
    }

    /** The source's own list, or a search for [Keyword.keyword]. */
    sealed interface Chip {
        /** The store's section: null for the source's list. */
        val keyword: String?

        data object Source : Chip {
            override val keyword: String? = null
        }

        data class Keyword(override val keyword: String) : Chip
    }

    sealed interface Result {
        data object Loading : Result

        /** [error]: the refresh that failed, leaving the stored [titles]. */
        data class Success(val titles: List<Manga>, val error: Throwable? = null) : Result
        data class Error(val throwable: Throwable) : Result
    }

    sealed interface Dialog {
        data class RemoveManga(val manga: Manga) : Dialog
        data class AddDuplicateManga(val manga: Manga, val duplicates: List<MangaWithChapterCount>) : Dialog
        data class ChangeMangaCategory(
            val manga: Manga,
            val initialSelection: List<CheckboxState.State<Category>>,
        ) : Dialog
        data class Migrate(val target: Manga, val current: Manga) : Dialog
    }
}

/**
 * What a section shows after [fetch]: its answer, [stored] when it had nothing to fetch with (null), or on failure
 * [stored] with the error, or the error alone when nothing is stored.
 */
internal suspend fun fetchResult(
    stored: List<Manga>?,
    fetch: suspend () -> List<Manga>?,
): RelatedTitlesSheetViewModel.Result = try {
    RelatedTitlesSheetViewModel.Result.Success(fetch() ?: stored.orEmpty())
} catch (e: Throwable) {
    // Only the screen closing stops it; a cancellation from inside the extension is a failure
    currentCoroutineContext().ensureActive()
    if (stored != null) {
        RelatedTitlesSheetViewModel.Result.Success(stored, error = e)
    } else {
        RelatedTitlesSheetViewModel.Result.Error(e)
    }
}
