package neiro.library

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import neiro.home.HomePreferences
import tachiyomi.presentation.core.util.collectAsState
import kotlin.math.abs

/** Whether the classic library's pages follow a swipe. */
@Composable
fun classicSwipe(): Boolean {
    val swipe by remember { HomePreferences.instance.classicSwipeCategories }.collectAsState()
    return swipe
}

/**
 * A page of the library: one view's series, scrolled on their own. A swipe brings the next view in on a page of its
 * own, which then stays as the library's; [id] tells pages apart.
 */
@Stable
internal class ViewPage(val id: Int, val gridState: LazyGridState, val listState: LazyListState)

/**
 * The library's pages: the one shown and, while a swipe is under way, the one coming in beside it. The series move with
 * the finger, edge to edge, and so do a view's pills; the strip at the top of the list, and pills both views have, stay
 * where they are and turn to the new view's halfway, unless the list is scrolled, when all comes in with its page.
 */
@Stable
internal class SwipePages(page: ViewPage) {
    var page by mutableStateOf(page)
        private set
    var incoming by mutableStateOf<ViewPage?>(null)
        private set

    /** The view on the [incoming] page. */
    var incomingView by mutableStateOf<Long?>(null)
        private set

    /** Where the strip and pills were last, for the incoming page's own to start at. */
    val strips = StripPlaces()

    private var offset by mutableFloatStateOf(0f)
    private var width = 1f

    /** 1 when the incoming page comes from the right, -1 from the left. */
    private var side = 1
    private var stripStays = true
    private var pillsStay = true
    private var settling: Job? = null

    /** The view to show once the incoming page has settled, null while the finger is down or the page goes back. */
    private var landing: ((Long) -> Unit)? = null

    /**
     * Starts bringing [view] in from [side] of a page [width] wide; [stripStays] while the strip is in full sight,
     * [pillsStay] when both views have the same pills.
     */
    fun start(view: Long, side: Int, width: Int, stripStays: Boolean, pillsStay: Boolean) {
        this.side = side
        this.width = width.toFloat().coerceAtLeast(1f)
        this.stripStays = stripStays
        this.pillsStay = stripStays && pillsStay
        offset = 0f
        incomingView = view
        incoming = ViewPage(page.id + 1, LazyGridState(), LazyListState())
    }

    /** Moves the pages to [dragged] from where they were, not past the incoming page or back past the start. */
    fun drag(dragged: Float) {
        offset = if (side > 0) dragged.coerceIn(-width, 0f) else dragged.coerceIn(0f, width)
    }

    /** Lets go at [velocity]: the incoming page comes in, then [onLand] is told its view, or without it goes back. */
    fun settle(scope: CoroutineScope, velocity: Float, onLand: ((Long) -> Unit)?) {
        landing = onLand
        val end = if (onLand != null) -side * width else 0f
        settling = scope.launch {
            animate(offset, end, velocity, spring(stiffness = Spring.StiffnessMediumLow, visibilityThreshold = 1f)) {
                    value,
                    _,
                ->
                drag(value)
            }
            finish()
        }
    }

    /** Ends the move under way at once, where it was going. */
    fun finish() {
        val next = incoming ?: return
        settling?.cancel()
        settling = null
        // The view first, so the page that stays never shows the old one
        landing?.let { land ->
            incomingView?.let(land)
            page = next
        }
        landing = null
        incoming = null
        incomingView = null
        offset = 0f
    }

    /** How far to the side [of]'s series are, read when drawing. */
    fun shift(of: ViewPage): Float = if (of === incoming) offset + side * width else offset

    /** Whether [of] is the page whose strip and pills show while they stay in place: the incoming one from halfway. */
    fun leads(of: ViewPage): Boolean = incoming == null || (of === incoming) == (abs(offset) > width / 2)

    /** Places [of]'s strip as the series move. */
    fun placeStrip(layer: GraphicsLayerScope, of: ViewPage) = place(layer, of, stripStays)

    /** Places [of]'s pills as the series move: with them, unless both views have the same pills. */
    fun placePills(layer: GraphicsLayerScope, of: ViewPage) = place(layer, of, pillsStay)

    private fun place(layer: GraphicsLayerScope, of: ViewPage, stays: Boolean) {
        if (incoming == null) return
        if (stays) {
            // One or the other: fading between the two washes out what they share
            layer.alpha = if (leads(of)) 1f else 0f
        } else {
            layer.translationX = shift(of)
        }
    }

    companion object {
        /** Keeps the shown page's place. */
        val Saver: Saver<SwipePages, Any> = listSaver(
            save = {
                val grid = it.page.gridState
                val list = it.page.listState
                listOf(
                    it.page.id,
                    grid.firstVisibleItemIndex,
                    grid.firstVisibleItemScrollOffset,
                    list.firstVisibleItemIndex,
                    list.firstVisibleItemScrollOffset,
                )
            },
            restore = { SwipePages(ViewPage(it[0], LazyGridState(it[1], it[2]), LazyListState(it[3], it[4]))) },
        )
    }
}

@Composable
internal fun rememberSwipePages(): SwipePages = rememberSaveable(saver = SwipePages.Saver) {
    SwipePages(ViewPage(0, LazyGridState(), LazyListState()))
}

/** Where the view strip and a view's pills are scrolled to, handed from one page's header to the next one's. */
internal class StripPlaces {
    private var strip: LazyListState? = null
    private var pills: Pair<Long, LazyListState>? = null

    /** The strip's state for a new header, starting where the last one's is. */
    fun strip(): LazyListState = from(strip).also { strip = it }

    /** The state of view [node]'s pills for a new header, starting where the last one's is when it showed them too. */
    fun pills(node: Long): LazyListState =
        from(pills?.takeIf { it.first == node }?.second).also { pills = node to it }

    private fun from(last: LazyListState?) =
        LazyListState(last?.firstVisibleItemIndex ?: 0, last?.firstVisibleItemScrollOffset ?: 0)
}

/**
 * A horizontal swipe brings in the view [neighbour] gives for its direction (1 the next, -1 the previous) on [pages],
 * then [onSelect]s it. A swipe towards no view is left alone, so the home screen's tabs take it. [stripInSight] is
 * whether the strip is in full sight, [samePills] whether a view has the same pills as the one shown.
 */
@Composable
internal fun Modifier.swipeViews(
    enabled: Boolean,
    pages: SwipePages,
    stripInSight: () -> Boolean,
    samePills: (Long) -> Boolean,
    neighbour: (Int) -> Long?,
    onSelect: (Long) -> Unit,
): Modifier {
    val latestInSight by rememberUpdatedState(stripInSight)
    val latestSamePills by rememberUpdatedState(samePills)
    val latestNeighbour by rememberUpdatedState(neighbour)
    val latestSelect by rememberUpdatedState(onSelect)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val scope = rememberCoroutineScope()
    // Leaving the library or turning swiping off mid-swipe
    DisposableEffect(pages, enabled) { onDispose(pages::finish) }
    if (!enabled) return this
    return this.pointerInput(pages, rtl) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            pages.finish()
            var dragged = 0f
            val start = awaitHorizontalTouchSlopOrCancellation(down.id) { change, over ->
                val view = latestNeighbour(if ((over < 0) != rtl) 1 else -1)
                if (view != null) {
                    change.consume()
                    dragged = over
                    pages.start(view, if (over < 0) 1 else -1, size.width, latestInSight(), latestSamePills(view))
                }
            } ?: return@awaitEachGesture
            val forward = dragged < 0
            pages.drag(dragged)
            val velocity = VelocityTracker()
            velocity.addPointerInputChange(start)
            var finished = false
            try {
                finished = horizontalDrag(start.id) { change ->
                    velocity.addPointerInputChange(change)
                    dragged += change.positionChange().x
                    change.consume()
                    pages.drag(dragged)
                }
            } finally {
                val speed = velocity.calculateVelocity().x
                val along = if (abs(speed) > FLING.toPx()) {
                    (speed < 0) == forward
                } else {
                    abs(dragged) > size.width * FAR
                }
                val lands = finished && along && (dragged < 0) == forward
                pages.settle(scope, speed, latestSelect.takeIf { lands })
            }
        }
    }
}

/** The part of the width a slow swipe has to cover. */
private const val FAR = 0.4f

/** The speed, per second, from which a short swipe counts. */
private val FLING = 400.dp
