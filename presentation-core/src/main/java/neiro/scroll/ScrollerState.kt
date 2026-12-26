package neiro.scroll

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import neiro.look.ScrollSpots
import tachiyomi.presentation.core.components.ThumbPosition

/** The padding of a list: what is over the start of its track, under it and beside it. */
internal data class ScrollerPadding(val top: Dp, val bottom: Dp, val end: Dp)

/** One list's scroller: where its thumb is, and the finger on it. */
@Stable
internal class ScrollerState(
    private val position: ThumbPosition,
    private val list: ScrollableState,
    private val density: Density,
) {
    var labels by mutableStateOf<ScrollLabels?>(null)
    var padding = ScrollerPadding(0.dp, 0.dp, 0.dp)

    private val thumbHeight = with(density) { THUMB.toPx() }

    /** How visible it is, 0 to 1. */
    val shown = Animatable(0f)

    /** How far the thumb has grown under a finger, and how far its label is out. */
    val grown = Animatable(0f)
    val said = Animatable(0f)

    /** The label, the last one while it goes, and whether there is one now. */
    var label by mutableStateOf<String?>(null)
    var hasWords by mutableStateOf(false)

    private var scrub: Scrub? = null
    var isHeld by mutableStateOf(false)
        private set

    /** Where the finger wants the list, as a share of it. A new one each time: the list may have moved since. */
    var goal by mutableStateOf<Goal?>(null)
        private set

    /** How far from the list's end side the finger is, and from its label to there. */
    var aside by mutableFloatStateOf(0f)
        private set
    var labelGap by mutableFloatStateOf(0f)

    /** The thumb's top, in pixels from the scroller's. */
    var top by mutableFloatStateOf(0f)
        private set
    private var held by mutableFloatStateOf(0f)
    private var hasTrack by mutableStateOf(false)

    val isShown: Boolean get() = hasTrack && (isHeld || shown.value > 0f)

    /** Whether it lies still, for a finger to take. */
    val isResting: Boolean get() = isShown && !isHeld && !list.isScrollInProgress

    class Goal(val share: Float)

    /**
     * Called while placing it, [height] high; reads the scrolling. [onScroll] when the list was scrolled otherwise.
     * Returns the thumb's top, null when the list doesn't scroll.
     */
    fun update(height: Int, onScroll: () -> Unit): Float? {
        val scrolls = with(density) {
            position.update(
                contentHeight = height,
                topPadding = padding.top.toPx(),
                bottomPadding = padding.bottom.toPx(),
                thumbHeight = thumbHeight,
                isThumbDragged = isHeld,
            )
        }
        hasTrack = scrolls
        if (!scrolls) return null
        if (position.reveal) onScroll()
        val at = if (isHeld) {
            position.trackTop + held.coerceAtMost(position.trackHeight)
        } else {
            position.thumbOffsetY
        }
        top = at
        return at
    }

    suspend fun scrollTo(goal: Goal) = position.scrollTo(goal.share)

    fun spots(): ScrollSpots {
        val held = grown.value
        val first = position.trackTop
        return ScrollSpots(
            top = top,
            height = thumbHeight,
            held = held,
            first = first,
            last = first + position.trackHeight + thumbHeight,
            place = if (held > 0f) place()?.let { first + it + thumbHeight / 2 } else null,
        )
    }

    val trackTop: Float get() = position.trackTop
    val trackBottom: Float get() = position.trackTop + position.trackHeight + thumbHeight

    /** The reader's place on the track. */
    private fun place(): Float? {
        val row = labels?.place?.invoke()?.let(position::startOf) ?: return null
        return Scrub.place(row, with(density) { padding.top.toPx() }, position.scrollRange, position.trackHeight)
    }

    /** Whether a finger [aside] from the end side and [y] down is on the thumb, or next to it. */
    fun isAt(aside: Float, y: Float): Boolean = with(density) {
        isShown && aside in 0f..TOUCH.toPx() && y > top - OVER.toPx() && y < top + thumbHeight + OVER.toPx()
    }

    fun grab(aside: Float) {
        val at = (top - position.trackTop).coerceIn(0f, position.trackHeight)
        scrub = Scrub(at, with(density) { CATCH.toPx() })
        held = at
        goal = null
        this.aside = aside
        isHeld = true
    }

    /** The finger goes down by [by], [aside] from the end side and [away] from where it took the thumb. */
    fun move(by: Float, aside: Float, away: Float): Boolean {
        this.aside = aside
        val scrub = scrub ?: return false
        val length = position.trackHeight
        if (by == 0f || length <= 0f) return false
        val catches = scrub.move(by, length, Scrub.speed(away, with(density) { STEP.toPx() }), place())
        held = scrub.at
        goal = Goal(scrub.at / length)
        return catches
    }

    fun release() {
        scrub = null
        isHeld = false
    }

    /** What the first row on screen is called; reads the scrolling. */
    fun words(): String? {
        val labels = labels ?: return null
        val top = labels.covered?.invoke() ?: with(density) { padding.top.roundToPx() }
        val enough = with(density) { ENOUGH.roundToPx() }
        val key = when (list) {
            is LazyListState -> list.layoutInfo.run {
                visibleItemsInfo.firstShown(top + viewportStartOffset, enough, { it.offset }, { it.size })?.key
            }
            is LazyGridState -> list.layoutInfo.run {
                visibleItemsInfo.firstShown(top + viewportStartOffset, enough, { it.offset.y }, { it.size.height })?.key
            }
            else -> null
        }
        return key?.let(labels.label)?.takeIf { it.isNotBlank() }
    }

    companion object {
        val THUMB = 48.dp

        /** How far from the side a finger can take the thumb, and how far over and under it. */
        val TOUCH = 48.dp
        private val OVER = 8.dp

        /** How far away the finger has to be for each slower speed. */
        private val STEP = 64.dp

        /** How far the finger goes before the thumb leaves the reader's place. */
        private val CATCH = 12.dp

        /** What has to show of a tall row for it to be the first one on screen. */
        private val ENOUGH = 24.dp

        /** As the bar's mark: quick to come, slower to go. */
        val COMES = spring<Float>(dampingRatio = 0.78f, stiffness = 800f)
        val GOES = spring<Float>(dampingRatio = 1f, stiffness = 320f)
    }
}
