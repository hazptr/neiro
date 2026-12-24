package neiro.story

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import dev.zacsweers.metrox.viewmodel.metroViewModel
import eu.kanade.presentation.manga.DownloadAction
import eu.kanade.tachiyomi.ui.manga.MangaViewModel
import neiro.chapters.ChapterSheetModel
import neiro.home.SeriesStand
import neiro.related.rememberSeriesRelated
import neiro.uploads.SeriesUploads
import tachiyomi.domain.manga.model.Manga
import kotlin.time.Instant

/** What the series page can do besides reading, from Mihon's screen; null where the series has no such thing. */
class StoryActions(
    val onBack: () -> Unit,
    val onLibrary: () -> Unit,
    val onDownload: ((DownloadAction) -> Unit)?,
    val onCategories: (() -> Unit)?,
    val onTracking: () -> Unit,
    val onWebView: (() -> Unit)?,
    val onCopyLink: (() -> Unit)?,
    val onShare: (() -> Unit)?,
    val onInterval: (() -> Unit)?,
    val onMigrate: (() -> Unit)?,
    val onNotes: () -> Unit,
    val onRefresh: () -> Unit,
    val onFilter: () -> Unit,
    val onCover: () -> Unit,
    val onSearch: (query: String, global: Boolean) -> Unit,
    val onTag: (String) -> Unit,
    val onCopy: (String) -> Unit,
)

/** The series page in one state: what Mihon's screen knows, where the series stands, and what to do with it. */
@Stable
class Story internal constructor(
    internal val state: MangaViewModel.State.Success,
    internal val nextUpdate: Instant?,
    internal val actions: StoryActions,
    internal val sheet: ChapterSheetModel,
    internal val list: StoryList,
    internal val model: StoryViewModel,
    internal val related: List<Manga>,
    internal val view: StoryView,
) {
    internal val manga: Manga get() = state.manga

    /** Until it is known, which takes a few frames, as far as the chapters tell. */
    internal val stands: SeriesStand.Kind
        get() = model.stand?.kind
            ?: if (state.hasReadChapters) SeriesStand.Kind.MIDDLE else SeriesStand.Kind.NOT_STARTED

    /** Whether there is nothing more to read. */
    internal val isRead: Boolean
        get() = stands == SeriesStand.Kind.UP_TO_DATE || stands == SeriesStand.Kind.FINISHED

    /** How many chapters the series' Show filters and hidden languages take off the list. */
    internal val filtered: Int
        get() {
            if (!state.filterActive || sheet.first.downloadedLocked) return 0
            val listed = state.chapters.size - state.listed.hidden.size
            return listed - state.processedChapters.size + state.listed.languages
        }

    /** Opens or folds the chapters before your place; what is on screen stays where it is. */
    internal fun toggleFold() {
        val shown = view.list ?: return
        val first = view.chaptersAt + if (view.foldOpen) list.rows else 0
        val at = shown.layoutInfo.visibleItemsInfo.firstOrNull { it.index == first }
        view.foldOpen = !view.foldOpen
        val now = view.chaptersAt + if (view.foldOpen) list.rows else 0
        if (at != null) shown.requestScrollToItem(now, -at.offset)
    }

    /** Shows the chapter nearest to [number], opening the fold for one before your place. */
    internal fun goTo(number: Double) {
        val shown = view.list ?: return
        val at = nearest(list.ordered, number) ?: return
        val isFolded = !view.foldOpen && list.folded.isNotEmpty()
        if (isFolded && at < list.rows) {
            view.foldOpen = true
            shown.requestScrollToItem(view.chaptersAt + at, -view.barHeight)
        } else {
            shown.requestScrollToItem(view.chaptersAt + at - if (isFolded) list.rows else 0, -view.barHeight)
        }
    }

    /** Says which list the page is in. */
    fun follow(list: LazyListState) {
        view.list = list
    }
}

/** What the page remembers while it is open. */
@Stable
internal class StoryView(aboutOpen: MutableState<Boolean>, foldOpen: MutableState<Boolean>) {
    var list: LazyListState? = null
    var aboutOpen by aboutOpen

    /** Whether the chapters before your place are listed. */
    var foldOpen by foldOpen

    /** The Groups sheet, while it is open. */
    var groups: GroupsAt? by mutableStateOf(null)

    /** The uploads of the chapters whose uploads are listed: whichever of them shows, they stay so. */
    private val opened = mutableStateSetOf<Long>()

    fun isOpen(uploads: SeriesUploads): Boolean = opened.isNotEmpty() && uploads.all.any { it.id in opened }

    fun toggle(uploads: SeriesUploads) {
        val ids = uploads.all.map { it.id }
        val _ = if (isOpen(uploads)) opened.removeAll(ids.toSet()) else opened.addAll(ids)
    }

    /** Where the cover is with the list at its top, in root pixels. */
    var frame by mutableStateOf(Rect.Zero)

    /** Where the first chapter is in the list. */
    var chaptersAt = 0

    /** What the bar covers of the list, in pixels. */
    var barHeight = 0

    /** Back to the top, where reading goes on, when [chapters] no longer has what the page was scrolled to. */
    fun keepPlace(chapters: StoryList) {
        val list = list ?: return
        val first = list.layoutInfo.visibleItemsInfo.firstOrNull() ?: return
        if (first.index > 0 && chapters.isLeftBehind(first.key)) list.requestScrollToItem(0)
    }

    /** How far the top of the page has scrolled, in pixels; infinite once it has left the list. */
    fun scrolled(): Float {
        val list = list ?: return 0f
        return if (list.firstVisibleItemIndex == 0) list.firstVisibleItemScrollOffset.toFloat() else Float.MAX_VALUE
    }
}

/** The Groups sheet, at [group]. */
@Immutable
internal class GroupsAt(val group: String?)

/** The series page's own state, before Mihon's is there, so both come at once. */
@Composable
fun storyOf(mangaId: Long): StoryViewModel {
    return metroViewModel<StoryViewModel>().also { it.start(mangaId) }
}

@Composable
fun rememberStory(
    state: MangaViewModel.State.Success,
    nextUpdate: Instant?,
    actions: StoryActions,
    sheet: ChapterSheetModel,
): Story {
    val aboutOpen = rememberSaveable { mutableStateOf(false) }
    val foldOpen = rememberSaveable { mutableStateOf(!ChapterOrderPreferences.instance.foldRead.get()) }
    val view = remember { StoryView(aboutOpen, foldOpen) }
    val related by rememberSeriesRelated(state)
    val model = storyOf(state.manga.id)
    val fromPlace = sheet.first.fromPlace
    val facts = sheet.first.facts
    val hidden = sheet.first.hiddenGroups
    val sorting = state.manga.sorting
    val key = listOf(state.chapterListItems, state.manga.chapterFlags, model.stand, fromPlace, facts, hidden)
    val list = remember(key, view.foldOpen) {
        StoryList.of(
            listed = state.chapterListItems,
            descending = state.manga.sortDescending(),
            stand = model.stand,
            fromPlace = fromPlace,
            open = view.foldOpen,
            byNumber = sorting == Manga.CHAPTER_SORTING_NUMBER || sorting == Manga.CHAPTER_SORTING_SOURCE,
            sources = facts?.let { StoryList.Sources(it, hidden) },
        )
    }
    SideEffect { view.keepPlace(list) }
    return Story(state, nextUpdate, actions, sheet, list, model, related, view)
}
