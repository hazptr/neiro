package neiro.story

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import dev.zacsweers.metrox.viewmodel.metroViewModel
import eu.kanade.presentation.manga.DownloadAction
import eu.kanade.tachiyomi.data.coil.ChapterThumbnailImage
import eu.kanade.tachiyomi.ui.manga.MangaViewModel
import kotlinx.coroutines.flow.first
import neiro.chapters.ChapterSheetModel
import neiro.downloads.KeptRow
import neiro.downloads.rememberNotOnSource
import neiro.home.HomePreferences
import neiro.look.BarScroll
import neiro.look.SeriesOpening
import neiro.look.SeriesOpening.FRAME_MS
import neiro.look.SeriesOpening.SLOW_FRAME_MS
import neiro.look.hasColumns
import neiro.look.isLow
import neiro.look.rememberStill
import neiro.place.SeriesStand
import neiro.preview.Banner
import neiro.preview.ChapterLanguages
import neiro.preview.rememberBanner
import neiro.related.rememberSeriesRelated
import neiro.track.AskOnPage
import neiro.track.PageTracking
import neiro.track.Touches
import neiro.uploads.SeriesUploads
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import tachiyomi.presentation.core.util.collectAsState
import tachiyomi.source.local.isLocal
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
    /** The series' kept rows, by URL. */
    val kept: Map<String, KeptRow>,
    internal val languages: ChapterLanguages,
    /** Null too where it isn't shown. */
    internal val banner: Banner?,
    /** The chapters are beside the series and come first. */
    val isAtEnd: Boolean,
) {
    internal val manga: Manga get() = state.manga

    internal val tracking: PageTracking get() = model.tracking!!

    /** Until it is known, which takes a few frames, as far as the chapters tell. */
    internal val stands: SeriesStand.Kind
        get() = model.stand?.kind
            ?: if (state.hasReadChapters) SeriesStand.Kind.MIDDLE else SeriesStand.Kind.NOT_STARTED

    /** Whether there is nothing more to read. */
    internal val isRead: Boolean
        get() = stands == SeriesStand.Kind.UP_TO_DATE || stands == SeriesStand.Kind.FINISHED

    /** Whether related series are at the page's top; else they follow the last chapter, which can be far away. */
    internal fun showsRelated(beside: Boolean): Boolean = related.isNotEmpty() && (beside || isRead)

    /** How many chapters the series' Show filters take off the list. */
    internal val filtered: Int
        get() = if (sheet.first.downloadedLocked) 0 else state.filteredOut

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

    /** The scroll state of the series beside its chapters. */
    @Composable
    fun paneScroll(): ScrollState {
        val scroll = rememberScrollState()
        DisposableEffect(view, scroll) {
            view.pane = scroll
            onDispose { view.pane = null }
        }
        return scroll
    }

    /** Says which list the page is in. */
    fun follow(list: LazyListState) {
        view.list = list
    }
}

/** How many chapters the Show filters take off the list; not those whose languages or other uploads aren't listed. */
internal val MangaViewModel.State.Success.filteredOut: Int
    get() = chapters.size - listed.hidden.size - processedChapters.size

/** The chapters whose numbers the page says: all that may be listed, whatever its filters hide. */
@Composable
internal fun MangaViewModel.State.Success.counted(): List<Chapter> = remember(chapters, listed, downloadedOnly) {
    val isAnyRead = !downloadedOnly || manga.isLocal()
    chapters.filter { it.id !in listed.hidden && (isAnyRead || it.isDownloaded) }.map { it.chapter }
}

/** What the page remembers while it is open. */
@Stable
internal class StoryView(
    foldOpen: Boolean,
    aboutOpen: Boolean = false,
    groupsOpen: Boolean = false,
    groupsAt: String? = null,
    opened: List<Long> = emptyList(),
    /** The bar at the top goes with the list where the series is over its chapters. */
    val bars: BarScroll = BarScroll(),
    isIn: Boolean = true,
) {
    /** Whether the series and its chapters are there. Until the page is in its place it has only its banner and its bars. */
    var isBuilt by mutableStateOf(isIn)
        private set

    /** How much of them is seen. */
    private var seen by mutableFloatStateOf(if (isIn) 1f else 0f)

    val isIn: Boolean get() = seen == 1f

    /** Goes on what is [built][isBuilt] last. */
    val comesIn: Modifier = Modifier.graphicsLayer { alpha = seen }

    fun build() {
        isBuilt = true
    }

    /** Lets them come in once they are built. */
    suspend fun comeIn(isStill: Boolean) {
        if (isIn) return
        snapshotFlow { isBuilt }.first { it }
        if (isStill) seen = 1f
        var last = 0L
        while (!isIn) {
            withFrameNanos { now ->
                // The frame that builds them may take long: nothing of this is skipped
                val millis = if (last == 0L) FRAME_MS else ((now - last) / 1e6f).coerceAtMost(SLOW_FRAME_MS)
                last = now
                seen = (seen + millis / FADE_MS).coerceAtMost(1f)
            }
        }
    }

    var list: LazyListState? = null

    /** What the series itself scrolls in where it stands beside its chapters. */
    var pane: ScrollState? by mutableStateOf(null)

    /** The last banner that was drawn: the header's menu is white from then on. */
    var banner: ChapterThumbnailImage? by mutableStateOf(null)

    var hasBanner = false

    /** The series', for the line that stands under it. */
    var color by mutableStateOf(Color.Unspecified)

    /** Whether the status bar's signs stand on it. */
    var isClockOnBanner by mutableStateOf(false)

    /** How much of the bar is there, 0 to 1: the header has the menu until then. */
    var bar: State<Float> by mutableStateOf(mutableFloatStateOf(0f))

    /** Beside the chapters, how far under the cover's top the middle of the header's menu is, in pixels, once it has one. */
    var menuAt by mutableFloatStateOf(Float.POSITIVE_INFINITY)
    var aboutOpen by mutableStateOf(aboutOpen)

    /** Whether the chapters before your place are listed. */
    var foldOpen by mutableStateOf(foldOpen)

    /** Whether the Groups sheet is open, and the group it opens at. */
    var groupsOpen by mutableStateOf(groupsOpen)
        private set
    var groupsAt = groupsAt
        private set

    fun openGroups(at: String? = null) {
        groupsAt = at
        groupsOpen = true
    }

    fun closeGroups() {
        groupsOpen = false
    }

    /** The uploads of the chapters whose uploads are listed: whichever of them shows, they stay so. */
    private val opened = mutableStateSetOf(*opened.toTypedArray())

    fun isOpen(uploads: SeriesUploads): Boolean = opened.isNotEmpty() && uploads.all.any { it.id in opened }

    fun toggle(uploads: SeriesUploads) {
        val ids = uploads.all.map { it.id }
        val _ = if (isOpen(uploads)) opened.removeAll(ids.toSet()) else opened.addAll(ids)
    }

    /** Where the cover is with the list at its top, in root pixels. */
    var frame by mutableStateOf(Rect.Zero)

    /** Where the first chapter is in the list. */
    var chaptersAt = 0

    /** Where the chapters' line starts in the list. */
    var lineAt = 0

    val touches = Touches()

    /** What stands under the cover, the room it takes with a tray open, and where that ends. */
    var underCover: LayoutCoordinates? = null
    var trayRoom = 0
    var trayEnd = 0

    private val scrolls: ScrollableState? get() = pane ?: list

    val isScrolling: Boolean get() = scrolls?.isScrollInProgress == true

    /** Moves the series up by [by] pixels at once. */
    fun scroll(by: Float) {
        val _ = scrolls?.dispatchRawDelta(by)
    }

    /** How high [StoryFoot] is, in pixels. */
    var footHeight by mutableIntStateOf(0)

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
        pane?.let { return it.value.toFloat() }
        val list = list ?: return 0f
        return if (list.firstVisibleItemIndex == 0) list.firstVisibleItemScrollOffset.toFloat() else Float.MAX_VALUE
    }

    /** [scrolled], or how far the chapters beside the series have where that is further: the banner over both goes by it. */
    fun gone(): Float {
        if (pane == null) return scrolled()
        val first = list?.layoutInfo?.visibleItemsInfo?.firstOrNull() ?: return scrolled()
        return maxOf(scrolled(), if (first.index == 0) -first.offset.toFloat() else Float.MAX_VALUE)
    }

    /** The [neiro.look.FootRail] of the list. */
    fun rail(): ClosedFloatingPointRange<Float>? {
        val layout = list?.layoutInfo ?: return null
        val rows = layout.visibleItemsInfo
        val seen = rows.firstOrNull() ?: return null
        val foot = layout.viewportStartOffset + layout.viewportSize.height
        val end = rows.last()
        return when {
            layout.totalItemsCount <= chaptersAt -> null
            seen.index > lineAt -> Float.NEGATIVE_INFINITY
            else -> rows.firstOrNull { it.index == lineAt }?.let { it.offset + it.size / 2f - foot }
                ?: Float.POSITIVE_INFINITY
        }?.let { start ->
            val last = if (end.key == LINE_END) (end.offset + end.size - foot).toFloat() else Float.POSITIVE_INFINITY
            start..maxOf(start, last)
        }
    }

    companion object {
        /** How long the series and its chapters take to come in. */
        private const val FADE_MS = 70

        /** Keeps what is open when the screen turns. */
        val Saver = listSaver<StoryView, Any?>(
            save = {
                listOf(it.foldOpen, it.aboutOpen, it.groupsOpen, it.groupsAt, it.opened.toLongArray(), it.bars.gone)
            },
            restore = {
                StoryView(
                    foldOpen = it[0] as Boolean,
                    aboutOpen = it[1] as Boolean,
                    groupsOpen = it[2] as Boolean,
                    groupsAt = it[3] as String?,
                    opened = (it[4] as LongArray).toList(),
                    bars = BarScroll(it[5] as Float),
                )
            },
        )
    }
}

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
    val view = rememberSaveable(saver = StoryView.Saver) {
        SeriesOpening.view(state.manga.id, foldOpen = !ChapterOrderPreferences.instance.foldRead.get())
    }
    val isStill = rememberStill()
    LaunchedEffect(view) { view.comeIn(isStill) }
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
            // Mihon's setting for gaps counts for these too
            sources = facts?.takeUnless { state.hideMissingChapters }?.let { StoryList.Sources(it, hidden) },
        )
    }
    SideEffect { view.keepPlace(list) }
    val kept = rememberNotOnSource(state.manga)
    val languages = remember(state.chapterListItems, kept) { ChapterLanguages.of(state.chapterListItems, kept) }
    // On a phone on its side it would take a third of the chapters' height
    val banner = rememberBanner(state.manga).takeUnless { hasColumns() && isLow() }
    val atEnd by HomePreferences.instance.seriesAtEnd.collectAsState()
    val isAtEnd = atEnd && hasColumns()
    val story = Story(state, nextUpdate, actions, sheet, list, model, related, view, kept, languages, banner, isAtEnd)
    AskOnPage(story)
    return story
}
