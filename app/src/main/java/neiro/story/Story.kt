package neiro.story

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import eu.kanade.presentation.manga.DownloadAction
import eu.kanade.tachiyomi.data.coil.ChapterThumbnailImage
import eu.kanade.tachiyomi.ui.manga.ChapterList
import eu.kanade.tachiyomi.ui.manga.MangaViewModel
import kotlinx.coroutines.flow.first
import neiro.chapters.ChapterSheetModel
import neiro.downloads.KeptRow
import neiro.home.HomePreferences
import neiro.look.BarScroll
import neiro.look.FoldPart
import neiro.look.ListUnfolds
import neiro.look.SeriesOpening
import neiro.look.UnfoldPlace
import neiro.look.hasColumns
import neiro.look.isLow
import neiro.look.rememberStill
import neiro.place.SeriesStand
import neiro.preview.Banner
import neiro.preview.ChapterLanguages
import neiro.preview.rememberBanner
import neiro.related.rememberSeriesRelated
import neiro.related.seriesRelatedOf
import neiro.track.PageTracking
import neiro.track.Touches
import neiro.track.TrackSlot
import neiro.track.TrackingOnPage
import neiro.uploads.SeriesUploads
import tachiyomi.domain.manga.model.Manga
import tachiyomi.presentation.core.util.collectAsState

/** What the series page can do besides reading, from Mihon's screen; null where the series has no such thing. */
class StoryActions(
    val onBack: () -> Unit,
    val onLibrary: () -> Unit,
    val onDownload: ((DownloadAction) -> Unit)?,
    val onCategories: (() -> Unit)?,
    val onEdit: (() -> Unit)?,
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
    internal val work: ChapterWork,
    internal val actions: StoryActions,
    internal val sheet: ChapterSheetModel,
    internal val list: StoryList,
    internal val model: StoryViewModel,
    internal val related: List<Manga>,
    internal val view: StoryView,
    /** Null too where it isn't shown. */
    internal val banner: Banner?,
    /** The chapters are beside the series and come first. */
    val isAtEnd: Boolean,
) {
    internal val state: MangaViewModel.State.Success = work.state

    internal val manga: Manga get() = state.manga

    /** While the read chapters unfold only those of them that are in sight. */
    val rows: List<ChapterList> get() = view.cut?.let(list::cutTo) ?: list.items

    /** The series' kept rows, by URL. */
    val kept: Map<String, KeptRow> get() = work.input.kept

    internal val languages: ChapterLanguages get() = work.languages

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

    /** Opens or folds the chapters before your place, under the word that does it. */
    internal fun toggleFold() = view.toggleFold(list)

    /** Shows the chapter nearest to [number], opening the fold for one before your place. */
    internal fun goTo(number: Double) {
        val shown = view.list ?: return
        val at = nearest(list.ordered, number) ?: return
        view.unfolds.settle()
        val isFolded = !view.foldOpen && list.folded.isNotEmpty()
        if (isFolded && at < list.rows) {
            view.openFold()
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

    /** Goes on what the page scrolls. */
    @Composable
    internal fun arrives(column: ArrivalColumn): Modifier =
        Modifier.fillMaxWidth().arrives(view.arrival, column, banner != null, isAtEnd)

    @Composable
    internal fun paneArrives(): Modifier = arrives(ArrivalColumn.SERIES).then(view.paneUnfolds.modifier())

    @Composable
    fun listArrives(isPane: Boolean): Modifier =
        arrives(if (isPane) ArrivalColumn.CHAPTERS else ArrivalColumn.WHOLE).then(view.unfolds.modifier())

    /** Says which list the page is in. */
    fun follow(list: LazyListState) {
        view.list = list
    }
}

/** How many chapters the Show filters take off the list; not those whose languages or other uploads aren't listed. */
internal val MangaViewModel.State.Success.filteredOut: Int
    get() = chapters.size - listed.hidden.size - processedChapters.size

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
    val arrival: Arrival = Arrival(isIn = true),
) {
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

    /** Whether the chapters before your place are open, or on their way there. */
    var foldOpen by mutableStateOf(foldOpen)
        private set

    /** Whether they are listed: until they are shut. */
    var isFoldListed by mutableStateOf(foldOpen)
        private set

    /** How many of them are listed while they unfold, null for all: the others would be under the screen's foot. */
    var cut: Int? by mutableStateOf(null)
        private set

    /** What is on its way open or shut among the chapters. */
    val unfolds = ListUnfolds({ list }) { list?.layoutInfo }

    fun openFold() {
        foldOpen = true
        isFoldListed = true
    }

    fun toggleFold(chapters: StoryList) {
        val isOpening = !foldOpen
        unfolds.settle { it !is FoldPart }
        val part = unfolds.parts.firstNotNullOfOrNull { it as? FoldPart }
            ?: chapters.foldPart(unfolds, chaptersAt, isOpening)?.also { cut = it.rows }
        foldOpen = isOpening
        isFoldListed = true
        val onEnd = {
            isFoldListed = foldOpen
            if (foldOpen) keepPlaceUncut(chapters)
            cut = null
        }
        if (part == null) onEnd() else unfolds.move(part, isOpening, onEnd = onEnd)
    }

    /** All of [chapters] come back in the fold: a list flung past it meanwhile finds its row only near where that was. */
    private fun keepPlaceUncut(chapters: StoryList) {
        val list = list ?: return
        val more = chapters.rows - (cut ?: return)
        val first = list.layoutInfo.visibleItemsInfo.firstOrNull() ?: return
        if (more > 0 && first.index >= chaptersAt + chapters.rows - more) {
            list.requestScrollToItem(first.index + more, -first.offset)
        }
    }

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

    /** Whether they are listed: until they are shut. */
    fun lists(uploads: SeriesUploads): Boolean = isOpen(uploads) || partOf(uploads) != null

    fun partOf(uploads: SeriesUploads): UploadsPart? = unfolds.parts.firstNotNullOfOrNull { part ->
        (part as? UploadsPart)?.takeIf { uploads.all.any { it.id in part.ids } }
    }

    private val places = HashMap<Long, UnfoldPlace>()

    /** How high they are in the list. */
    fun placeOf(uploads: SeriesUploads): UnfoldPlace = places.getOrPut(uploads.all.minOf { it.id }, ::UnfoldPlace)

    fun toggle(uploads: SeriesUploads) {
        val ids = uploads.all.mapTo(HashSet()) { it.id }
        val isOpening = !isOpen(uploads)
        // The rows are about to be others then
        val isFolding = unfolds.parts.any { it is FoldPart }
        unfolds.settle { it is FoldPart }
        val part = partOf(uploads)
            ?: UploadsPart.of(ids, placeOf(uploads), unfolds, chapterItems, isOpening).takeUnless { isFolding }
        val _ = if (isOpening) opened.addAll(ids) else opened.removeAll(ids)
        if (part != null) unfolds.move(part, isOpening)
    }

    /** Where the cover is with the list at its top, in root pixels. */
    var frame by mutableStateOf(Rect.Zero)

    /** Where the first chapter is in the list, and how many rows there are. */
    var chaptersAt = 0
    var rows = 0
    private val chapterItems get() = chaptersAt..<chaptersAt + rows

    /** Where the chapters' line starts in the list. */
    var lineAt = 0

    val touches = Touches { listOfNotNull(list, pane).any { it.isScrollInProgress } }

    /** What stands under the cover, once it does. */
    var track: TrackSlot? = null
        private set

    /** [hasRow]: with room for the trackers from the start. */
    fun trackSlot(hasRow: Boolean): TrackSlot =
        track ?: TrackSlot(hasRow, foot = { footHeight.toFloat() }, bar = { topBarHeight }).also { track = it }

    val paneUnfolds = ListUnfolds({ pane }) { null }

    /** [unfolds] of the side the series is on. */
    val across: ListUnfolds get() = if (pane != null) paneUnfolds else unfolds

    /** Opens or shuts [part] of the series, over the chapters: at once where that isn't seen, or would pull the page down. */
    fun moveHeader(part: ListUnfolds.Part, isOpening: Boolean, onEnd: () -> Unit) {
        val isSeen = scrolled() != Float.MAX_VALUE && (isOpening || fillsWithout(part.height(across)))
        across.move(part, isOpening, isAtOnce = !isSeen, onEnd)
    }

    /**
     * Whether what comes or goes under the cover by itself moves nothing under the finger: that place is in sight and the
     * page at rest, or all of the header has left.
     */
    fun isStill(): Boolean {
        val scrolled = scrolled()
        if (scrolled == Float.MAX_VALUE) return true
        // The chapters beside the series too: a banner lowers both
        val isScrolling = listOfNotNull(list, pane).any { it.isScrollInProgress }
        return !isScrolling && !touches.isDown && scrolled <= (frame.bottom - topBarHeight).coerceAtLeast(0f)
    }

    /** Waits for [isStill]. */
    suspend fun untilStill() {
        val _ = snapshotFlow { isStill() }.first { it }
    }

    /** Whether the page stays where it is when it gets lower by [height] pixels over the chapters. */
    private fun fillsWithout(height: Int): Boolean {
        pane?.let { return it.value == 0 || it.value <= it.maxValue - height }
        val last = chapterItems.last
        val seen = unfolds.info?.visibleItemsInfo?.lastOrNull { it.index <= last } ?: return false
        return unfolds.reaches(seen.offset + seen.size - height, maxOf(seen.index + 1, chaptersAt)..last)
    }

    /** How high [StoryFoot] is, in pixels. */
    var footHeight by mutableIntStateOf(0)

    /** What the bar covers of the list, in pixels. */
    var barHeight = 0

    /** How far down the bar goes over the series, in pixels. */
    var topBarHeight = 0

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
        val foot = layout.viewportStartOffset + layout.viewportSize.height - unfolds.room
        // While something unfolds there is more under it
        val end = rows.lastOrNull { it.key == LINE_END } ?: rows.last()
        return when {
            layout.totalItemsCount <= chaptersAt -> null

            seen.index > lineAt -> Float.NEGATIVE_INFINITY

            else -> rows.firstOrNull { it.index == lineAt }
                ?.let { it.offset + it.size / 2f - foot - unfolds.up(ListUnfolds.LEAD) }
                ?: Float.POSITIVE_INFINITY
        }?.let { start ->
            val last = if (end.key == LINE_END) end.offset + end.size - foot - unfolds.up() else Float.POSITIVE_INFINITY
            start..maxOf(start, last)
        }
    }

    companion object {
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
    val _ = seriesRelatedOf(mangaId)
    val context = LocalContext.current
    return viewModel { SeriesModels.of(context).story(mangaId) }.also { it.start(mangaId) }
}

@Composable
fun rememberStory(state: MangaViewModel.State.Success, actions: StoryActions, sheet: ChapterSheetModel): Story {
    val view = rememberSaveable(saver = StoryView.Saver) {
        SeriesOpening.view(state.manga.id, foldOpen = !ChapterOrderPreferences.instance.foldRead.get())
    }
    val isStill = rememberStill()
    LaunchedEffect(view) { view.arrival.run(isStill) }
    val related by rememberSeriesRelated(state)
    val model = storyOf(state.manga.id)
    val work = checkNotNull(sheet.first.work)
    val list = work.list(view.isFoldListed)
    SideEffect { view.keepPlace(list) }
    // On a phone on its side it would take a third of the chapters' height
    val banner = rememberBanner(state.manga, view::untilStill).takeUnless { hasColumns() && isLow() }
    val atEnd by HomePreferences.instance.seriesAtEnd.collectAsState()
    val isAtEnd = atEnd && hasColumns()
    val story = Story(work, actions, sheet, list, model, related, view, banner, isAtEnd)
    TrackingOnPage(story)
    return story
}
