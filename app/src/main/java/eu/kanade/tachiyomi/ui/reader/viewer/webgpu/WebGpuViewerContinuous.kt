package eu.kanade.tachiyomi.ui.reader.viewer.webgpu

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import ca.mpreg.webgpuviewer.viewer.ImagePage
import ca.mpreg.webgpuviewer.viewer.ImageViewerContinuous
import ca.mpreg.webgpuviewer.viewer.ImageViewerContinuousState
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.model.ViewerChapters
import eu.kanade.tachiyomi.ui.reader.viewer.mouseWheelInput
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import neiro.reader.HighQualityReader
import neiro.reader.StripReading
import kotlin.math.max

class WebGpuViewerContinuous(activity: ReaderActivity, val useGap: Boolean = false) :
    WebGpuViewer(activity, isReversed = false, isVertical = true, viewerState = ImageViewerContinuousState()) {

    override val isContinuous: Boolean get() = true

    // How many pages the viewport shows depends on the zoom, and a page on screen has to be
    // decoded rather than merely reserved - so the window follows what the last frame reached.
    override val preloadAhead get() = max(3, state.pagesBelow)
    override val preloadBehind get() = max(2, state.pagesAbove)

    override val cacheSize get() = 2 + 2 * max(4, state.pagesAbove + state.pagesBelow)

    private val state get() = viewerState as ImageViewerContinuousState

    @Composable
    override fun Content(modifier: Modifier) {
        ImageViewerContinuous(modifier = modifier.mouseWheelInput(this), state = state)
    }

    // A step of the library's own pinch, which is private: it offsets x like the paged viewer does, but scrolls y
    // from the top of the screen
    override fun zoomBy(factor: Float, focus: Offset) {
        if (state.width <= 0 || state.height <= 0) return
        val scale = (state.scale * factor).coerceIn(state.minScale, state.maxScale)
        val diff = 1 / scale - 1 / state.scale
        val maxOffsetX = max(0f, (scale - 1) / (2 * scale))
        val offsetX = state.offsetX + (focus.x / state.width - 0.5f) * diff
        state.offsetX = offsetX.coerceIn(-maxOffsetX, maxOffsetX)
        state.scale = scale
        state.scrollBy(-focus.y * diff)
        state.invalidate()
    }

    override val isScrollable = true

    private var scrollEnd: Job? = null

    override fun scrollBy(distance: Float) {
        // The state reports progress and the ends of the chapters only while panning or flinging, so this passes for a
        // drag until it stops
        state.isPanning = true
        state.scrollBy(distance)
        state.invalidate()
        scrollEnd?.cancel()
        scrollEnd = scope.launch {
            delay(SCROLL_END_DELAY_MS)
            state.isPanning = false
            state.invalidate()
        }
    }

    // What the last frame reached, as preloadAhead and preloadBehind have it
    private var reachedAhead = preloadAhead
    private var reachedBehind = preloadBehind

    /**
     * Asks for the pages a frame reaches past those of the one before: pages come in shorter than they were while
     * loading, and zooming out shows more, both without a turn of the page.
     */
    private fun preloadReached() {
        val ahead = preloadAhead
        val behind = preloadBehind
        val isFurther = ahead > reachedAhead || behind > reachedBehind
        reachedAhead = ahead
        reachedBehind = behind
        if (isFurther) scope.launch { currentPage?.let { preloadPages(it) } }
    }

    init {
        // Each frame ends with fetching the pages next to those it reached
        val fetchPage = state.fetchPage
        state.fetchPage = { index ->
            preloadReached()
            fetchPage?.invoke(index)
        }

        state.backgroundColor = readerBackgroundColor()

        state.onViewport = onViewport@{ lastWhole ->
            val readThrough = lastWhole.takeIf { isReadThrough(it) }
            val pageChanged = readThrough !== lastReadThrough
            if (pageChanged) {
                lastReadThrough = readThrough
                readThrough?.let { select(it) }
            }

            val top = pageAtTop()
            if (pageChanged || top !== lastTop) {
                lastTop = top
                selectMusic(readThrough, top)
            }

            // Pages that load after a zoom are no reason to close the menu, nor to open it
            if (!state.isPanning && !state.isFlinging) return@onViewport

            val page0 = state.getPage(0)
            val edge = (page0 is TransitionPage && page0.prevChapter == null) ||
                (readThrough is TransitionPage && readThrough.nextChapter == null)

            val first = wasAtEdge == null
            val edgeChanged = edge != wasAtEdge
            wasAtEdge = edge
            if (edge) {
                if (edgeChanged) scope.launch { activity.showMenu() }
            } else if (!first && (edgeChanged || pageChanged) && !activity.isScrollingThroughPages) {
                scope.launch { activity.hideMenu() }
            }
        }
    }

    /** Null until the first frame, so opening mid-document neither shows nor hides. */
    @Volatile
    private var wasAtEdge: Boolean? = null

    @Volatile
    private var lastReadThrough: ImagePage? = null

    @Volatile
    private var lastTop: ViewerPage? = null

    private val reading = StripReading()

    /**
     * Mark [imagePage] read - its bottom has cleared the viewport, which is later than
     * onPageChange's "top arrived" and the reason this mode selects from here: scrolling up to
     * reveal the page above would otherwise walk progress back past pages still on screen.
     */
    private fun select(imagePage: ImagePage) {
        val page = readerPageFor(imagePage) ?: return
        reading.read(page)
        scope.launch { activity.onPageSelected(page, selectMusic = false) }
    }

    private fun isReadThrough(imagePage: ImagePage?): Boolean {
        val top = currentPage
        return reading.counts(
            item = imagePage?.let { if (it is TransitionPage) it.item() else viewerPageFor(it)?.item() },
            isAbove = imagePage != null && imagePage === state.getPage(-1),
            top = top?.item(),
            isSliver = isSliverAtTop(),
            next = { top?.next?.item() },
        )
    }

    private fun TransitionPage.item() = StripReading.Item.Transition(prevChapter)

    private fun ViewerPage.item(): StripReading.Item = when (this) {
        is ViewerReaderPage -> StripReading.Item.Page(page)
        else -> StripReading.Item.Transition(prevChapter)
    }

    /**
     * The page at the top of the screen, past one that only a sliver is left of: after a jump the page sits right at
     * the top, and the slightest scroll up makes the one above it the current one.
     */
    private fun pageAtTop(): ViewerPage? {
        val page = currentPage ?: return null
        return if (isSliverAtTop()) page.next ?: page else page
    }

    private fun isSliverAtTop(): Boolean {
        val left = state.getPage(0)?.let { state.getPageSlotHeight(it) - state.scrollY } ?: return false
        return left * state.scale < state.height * SLIVER
    }

    /**
     * No music while a transition is on screen, though a short page after it can be read through already. The page
     * after it plays once the transition has left the screen: it can be far taller, and is read through much later.
     */
    private fun selectMusic(readThrough: ImagePage?, top: ViewerPage?) {
        val topPage = (top as? ViewerReaderPage)?.page
        val page = when {
            readThrough == null -> topPage
            readThrough is TransitionPage -> topPage?.takeIf { it.chapter == readThrough.nextChapter }
            else -> (readerPageFor(readThrough) ?: topPage)?.takeIf { it.chapter == topPage?.chapter }
        }
        // Read through downwards, or at the top of the screen on the way up
        val next = (readThrough as? TransitionPage)?.nextChapter
        val previous = (top as? ViewerTransitionPage)?.prevChapter
        scope.launch {
            if (page != null) activity.onMusicPageSelected(page) else onTransitionSelected(previous, next)
        }
    }

    private fun readerPageFor(imagePage: ImagePage): ReaderPage? {
        // Off the page itself: a transition page is never currentPage (the scroll walk stops
        // before it), so it is the first thing a preload evicts.
        if (imagePage is TransitionPage) return reading.endOf(imagePage.prevChapter)

        // Only an image page needs the lookup - nothing on it names its ReaderPage. Evicted
        // means scrolled well clear of, so there is no progress left to report.
        return (viewerPageFor(imagePage) as? ViewerReaderPage)?.page
    }

    override fun destroy() {
        state.onViewport = null
        lastReadThrough = null
        lastTop = null
        wasAtEdge = null
        super.destroy()
    }

    /** As far as the standard strip, and at once without page transitions. */
    private fun scrollByStep(direction: Int) {
        val distance = direction * state.height * 3 / 4f
        if (general.usePageTransitions) state.animateScroll(distance) else scrollBy(distance)
    }

    override fun moveRight() = scrollByStep(1)

    override fun moveLeft() = scrollByStep(-1)

    override fun setChapters(chapters: ViewerChapters) {
        val isOpening = currentPage == null
        super.setChapters(chapters)
        if (isOpening) (currentPage as? ViewerReaderPage)?.let { reading.landedOn(it.page) }
    }

    override fun pageAt(offset: Offset): ReaderPage? {
        val pressed = HighQualityReader.stripPageAt(
            x = offset.x,
            y = offset.y,
            scale = state.scale,
            offsetX = state.offsetX,
            scrollY = state.scrollY,
            height = state.height,
            pages = (0..ImageViewerContinuousState.MAX_VISIBLE_PAGES).asSequence().map(state::getPage)
                .takeWhile { it != null }.filterNotNull(),
            pageHeight = state::getPageHeight,
            slotHeight = state::getPageSlotHeight,
        )
        return pressed?.let { (viewerPageFor(it) as? ViewerReaderPage)?.page }
    }

    override fun moveToPage(page: ReaderPage) {
        super.moveToPage(page)
        reading.landedOn(page)
        wasAtEdge = null
        lastReadThrough = null
        lastTop = null
        // Also for a jump to the page already showing, which turns nothing to slide in.
        state.resetScroll()
    }

    override fun animateTurn(direction: Int, fromSpread: ImagePage) {
        state.animateSlideIn(direction)
    }
}

/** Long enough to bridge the frames between steps of a scroll. */
private const val SCROLL_END_DELAY_MS = 100L

/** Of the height of the screen. */
private const val SLIVER = 0.1f
