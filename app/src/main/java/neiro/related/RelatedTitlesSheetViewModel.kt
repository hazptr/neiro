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
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.SManga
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
import logcat.LogPriority
import mihon.core.metro.AppCoroutineScope
import mihon.domain.manga.model.toDomainManga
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
import tachiyomi.domain.manga.interactor.NetworkToLocalManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaUpdate
import tachiyomi.domain.manga.model.MangaWithChapterCount
import kotlin.time.Clock

/**
 * The "More like this" sheet of one series screen, shared by the row and the overflow entry that open it. Each chip
 * loads only when it's first selected: the source's list from [RelatedTitlesCache], a keyword with one search of its
 * first page, cached there for the session. The titles stay the source's data until one is opened or long-pressed,
 * which makes it a local entry. Long-press adds to or removes from the library as Browse does.
 */
@AssistedInject
class RelatedTitlesSheetViewModel(
    @Assisted private val mangaId: Long,
    @AppCoroutineScope private val appScope: CoroutineScope,
    private val getManga: GetManga,
    private val networkToLocalManga: NetworkToLocalManga,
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

    /** The series and source the screen shows; the sheet's chips come from them. */
    fun bind(manga: Manga, source: Source) {
        if (manga.id != mangaId) return
        this.manga = manga
        this.source = source
    }

    fun open() {
        val manga = manga ?: return
        val capabilities = RelatedTitlesSupport.capabilities(source)
        val chips = buildList {
            // A list the source already answered empty has nothing to show
            if (capabilities.fromSource && RelatedTitlesCache.get(mangaId)?.isEmpty() != true) add(Chip.Source)
            if (capabilities.bySearch) RelatedTitlesSupport.keywords(manga.title).forEach { add(Chip.Keyword(it)) }
        }
        if (chips.isEmpty()) return
        mutableState.update {
            it.copy(
                open = true,
                sourceName = source?.name.orEmpty(),
                chips = chips,
                selected = it.selected?.takeIf { selected -> selected in chips } ?: chips.first(),
            )
        }
        load(mutableState.value.selected!!)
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
        load(chip, retry = true)
    }

    private fun load(chip: Chip, retry: Boolean = false) {
        val manga = manga ?: return
        val source = source ?: return
        val current = state.value.results[chip]
        if (current is Result.Success || current is Result.Loading || (!retry && current is Result.Error)) return
        cached(chip)?.let { return setResult(chip, Result.Success(it.map { m -> m.toDomainManga(source.id) })) }
        setResult(chip, Result.Loading)
        // Not cancelled by switching chips: the answer is cached for the next time
        viewModelScope.launch(Dispatchers.IO) {
            val result = try {
                val found = when (chip) {
                    Chip.Source -> RelatedTitlesCache.fetch(source, manga)
                    is Chip.Keyword -> {
                        val catalogue = source as? CatalogueSource ?: error("Not a catalogue source")
                        RelatedTitlesCache.search(catalogue, manga, chip.keyword)
                    }
                }
                Result.Success(found.map { it.toDomainManga(source.id) })
            } catch (e: Throwable) {
                // Only the screen closing stops it; a cancellation from inside the extension is a failure
                currentCoroutineContext().ensureActive()
                logcat(LogPriority.WARN, e) { "Related titles failed for ${source.name}" }
                Result.Error(e)
            }
            setResult(chip, result)
        }
    }

    private fun cached(chip: Chip): List<SManga>? = when (chip) {
        Chip.Source -> RelatedTitlesCache.get(mangaId)
        is Chip.Keyword -> RelatedTitlesCache.getSearch(mangaId, chip.keyword)
    }

    private fun setResult(chip: Chip, result: Result) {
        mutableState.update { it.copy(results = it.results + (chip to result)) }
    }

    /** The title as the library has it once it's an entry there, else as the source gave it. */
    @Composable
    fun observe(initial: Manga): androidx.compose.runtime.State<Manga> {
        return produceState(initialValue = initial, initial.url, initial.source) {
            getManga.subscribe(initial.url, initial.source).filterNotNull().collect { value = it }
        }
    }

    /** [manga] as a local entry, inserted if it isn't one yet. */
    suspend fun toLocal(manga: Manga): Manga = if (manga.id > 0) manga else networkToLocalManga(manga)

    /** Browse's long-press: remove a library entry after asking, warn of duplicates, or add (maybe asking where). */
    suspend fun onLongClick(manga: Manga) {
        val local = toLocal(manga)
        val duplicates = getDuplicateLibraryManga(local)
        when {
            local.favorite -> setDialog(Dialog.RemoveManga(local))
            duplicates.isNotEmpty() -> setDialog(Dialog.AddDuplicateManga(local, duplicates))
            else -> addFavorite(local)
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
        val dialog: Dialog? = null,
    )

    /** The source's own list, or a search for [Keyword.keyword]. */
    sealed interface Chip {
        data object Source : Chip
        data class Keyword(val keyword: String) : Chip
    }

    sealed interface Result {
        data object Loading : Result
        data class Success(val titles: List<Manga>) : Result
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
