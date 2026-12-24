package neiro.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import dev.zacsweers.metro.Inject
import eu.kanade.domain.manga.interactor.UpdateManga
import eu.kanade.domain.track.interactor.AddTracks
import eu.kanade.presentation.category.components.ChangeCategoryDialog
import eu.kanade.presentation.manga.DuplicateMangaDialog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import mihon.core.metro.AppCoroutineScope
import mihon.core.navigation.CategoryRoute
import mihon.core.navigation.LocalNavigator
import mihon.core.navigation.MangaRoute
import mihon.feature.migration.dialog.MigrateMangaDialog
import tachiyomi.core.common.preference.CheckboxState
import tachiyomi.core.common.preference.mapAsCheckboxState
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.category.interactor.SetMangaCategories
import tachiyomi.domain.category.model.Category
import tachiyomi.domain.chapter.interactor.SetMangaDefaultChapterFlags
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.interactor.GetDuplicateLibraryManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaWithChapterCount
import tachiyomi.domain.source.service.SourceManager

/** Adds series to the library as Browse does: warns of duplicates and asks for the category ([AddSeriesDialogs]). */
@Inject
@Stable
class AddSeries(
    @AppCoroutineScope private val scope: CoroutineScope,
    private val getDuplicates: GetDuplicateLibraryManga,
    private val getCategories: GetCategories,
    private val setCategories: SetMangaCategories,
    private val setDefaultChapterFlags: SetMangaDefaultChapterFlags,
    private val updateManga: UpdateManga,
    private val addTracks: AddTracks,
    private val sourceManager: SourceManager,
    private val libraryPreferences: LibraryPreferences,
) {
    internal sealed interface Dialog {
        val manga: Manga

        data class Duplicates(override val manga: Manga, val duplicates: List<MangaWithChapterCount>) : Dialog
        data class Migrate(override val manga: Manga, val from: Manga) : Dialog
        data class Categories(
            override val manga: Manga,
            val selection: List<CheckboxState.State<Category>>,
        ) : Dialog
    }

    private val mutableDialog = MutableStateFlow<Dialog?>(null)
    internal val dialog: StateFlow<Dialog?> = mutableDialog.asStateFlow()

    private val mutableAdded = MutableSharedFlow<Manga>(extraBufferCapacity = 1)
    val added: SharedFlow<Manga> = mutableAdded.asSharedFlow()

    fun start(manga: Manga) {
        scope.launch {
            val duplicates = getDuplicates(manga)
            if (duplicates.isEmpty()) add(manga) else show(Dialog.Duplicates(manga, duplicates))
        }
    }

    internal fun show(dialog: Dialog?) {
        mutableDialog.value = dialog
    }

    internal fun add(manga: Manga) {
        scope.launch {
            val categories = getCategories.await().filterNot { it.isSystemCategory }
            val default = libraryPreferences.defaultCategory.get()
            when {
                categories.any { it.id == default.toLong() } -> addTo(manga, listOf(default.toLong()))
                default == 0 || categories.isEmpty() -> addTo(manga, emptyList())
                else -> {
                    val before = getCategories.await(manga.id).map { it.id }
                    show(Dialog.Categories(manga, categories.mapAsCheckboxState { it.id in before }))
                }
            }
        }
    }

    internal fun addTo(manga: Manga, categories: List<Long>) {
        scope.launch {
            setCategories.await(manga.id, categories)
            setDefaultChapterFlags.await(manga)
            if (updateManga.awaitUpdateFavorite(manga.id, true)) mutableAdded.emit(manga)
            addTracks.bindEnhancedTrackers(manga, sourceManager.getOrStub(manga.source))
        }
    }
}

/** What [add] asks; [onLeave] when another screen opens from it. */
@Composable
fun AddSeriesDialogs(add: AddSeries, onLeave: () -> Unit = {}) {
    val navigator = LocalNavigator.current
    val shown by add.dialog.collectAsStateWithLifecycle()
    val onDismissRequest = { add.show(null) }
    val open = { route: NavKey ->
        onDismissRequest()
        onLeave()
        navigator.push(route)
    }
    when (val dialog = shown) {
        is AddSeries.Dialog.Duplicates -> DuplicateMangaDialog(
            duplicates = dialog.duplicates,
            onDismissRequest = onDismissRequest,
            onConfirm = { add.add(dialog.manga) },
            onOpenManga = { open(MangaRoute(it.id)) },
            onMigrate = { add.show(AddSeries.Dialog.Migrate(dialog.manga, it)) },
        )
        is AddSeries.Dialog.Migrate -> MigrateMangaDialog(
            current = dialog.from,
            target = dialog.manga,
            onClickTitle = { open(MangaRoute(dialog.from.id)) },
            onDismissRequest = onDismissRequest,
        )
        is AddSeries.Dialog.Categories -> ChangeCategoryDialog(
            initialSelection = dialog.selection,
            onDismissRequest = onDismissRequest,
            onEditCategories = { open(CategoryRoute) },
            onConfirm = { include, _ -> add.addTo(dialog.manga, include) },
        )
        null -> {}
    }
}
