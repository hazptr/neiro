package neiro.look

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.max

/**
 * How far a page's two bars have gone with its list: the header up, the tabs at the foot down. Both go and come by the
 * same share, so they start and end together, and are whole when the list comes to rest. At the list's top both are
 * there, at its end the tabs, in the room kept for them. [way] is how far the tabs have to go, 0 where they stay.
 */
@Stable
class BarScroll(gone: Float = 0f, foot: Float = 0f, scrolled: Float = 0f, private val way: () -> Int = { 0 }) {
    /** The header's share. */
    var gone by mutableFloatStateOf(gone)
        private set

    /** The tabs' share, as far as the list's top lets them go: see [footGone]. */
    var foot by mutableFloatStateOf(foot)
        private set

    /** The header's height, under the clock. */
    var height by mutableIntStateOf(0)

    /** How far the list scrolls before the header is up at the clock. */
    var start: () -> Int by mutableStateOf({ 0 })

    /** How much of a list at its top a swipe has brought in, 0 to 1: the bars come with it. */
    var brought: () -> Float by mutableStateOf({ 0f })

    /** They stay: the app has them so, or what the page does now. */
    var stays by mutableStateOf(false)
    private var reasons by mutableIntStateOf(0)
    val isFixed: Boolean get() = stays || reasons > 0

    /** The page's list, first; a swipe brings another. */
    private val lists = mutableStateListOf<ScrollRoom>()

    /** How far a list that isn't among [lists] has been scrolled. */
    var scrolled by mutableFloatStateOf(scrolled)
        private set
    private var isHeld by mutableStateOf(false)

    private var moving: Job? = null
    private var isMoving by mutableStateOf(false)

    /** They made way for something, wherever the list is. */
    private var isOut by mutableStateOf(false)

    private val above: Float get() = lists.firstOrNull()?.above?.toFloat() ?: scrolled
    private val below: Float get() = lists.firstOrNull()?.below?.toFloat() ?: FAR.toFloat()

    /** Whether they are there, or on the way. */
    val isShown: Boolean get() = gone < 0.5f

    /** How many pixels of the header are gone: no more than the list has scrolled, which would leave a gap there. */
    fun headerGone(): Float {
        if (gone == 0f) return 0f
        return minOf(gone * height, above - start()).coerceAtLeast(0f) * (1 - brought())
    }

    /** The share of their way the tabs are gone. */
    fun footGone(): Float {
        val way = way()
        return if (foot == 0f || way == 0) 0f else minOf(foot, above / way) * (1 - brought())
    }

    val connection = object : NestedScrollConnection {
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (consumed.y != 0f || available.y != 0f) scroll(-consumed.y, isAtTop = available.y > 0)
            return Offset.Zero
        }

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            isHeld = false
            return Velocity.Zero
        }
    }

    /** On what is round the list. */
    val list: Modifier = Modifier.nestedScroll(connection)

    /** The list went down by [by] pixels, or up. */
    private fun scroll(by: Float, isAtTop: Boolean) {
        isHeld = true
        scrolled = if (isAtTop) 0f else (scrolled + by).coerceAtLeast(0f)
        if (by == 0f || isFixed) return
        moving?.cancel()
        isOut = false
        val way = way()
        val share = by / max(max(height, way), 1)
        gone = (gone + share).coerceIn(0f, 1f)
        if (way == 0) return
        val room = if (by > 0) minOf(above, below) else above
        foot = (foot + share).coerceIn(0f, (room / way).coerceIn(0f, 1f))
    }

    /** Whether the list is far enough down for both to be whole out of sight. */
    private val canGo: Boolean
        get() {
            val past = above - start()
            return isOut || (above >= way() && (past <= 0 || past >= height))
        }

    private val isWhole: Boolean
        get() = when {
            gone == 0f && foot == 0f -> true
            isFixed || !canGo -> false
            else -> gone == 1f && foot == footOut()
        }

    private fun footOut(): Float = if (way() == 0 || below < way()) 0f else 1f

    /** Makes them whole each time the list has come to rest, there or gone, whatever it was that moved it. */
    suspend fun settle() =
        snapshotFlow { !isMoving && !(lists.firstOrNull()?.isScrolling ?: isHeld) && !isWhole }
            .collect { if (it) move(!isFixed && canGo && !isShown) }

    suspend fun show() = move(isGone = false)

    /** Out of the way of what needs their place. */
    suspend fun hide() {
        if (isFixed) return
        isOut = true
        move(isGone = true)
    }

    /** There at once, on a page that doesn't show. */
    fun reset() {
        moving?.cancel()
        gone = 0f
        foot = 0f
        scrolled = 0f
    }

    private suspend fun move(isGone: Boolean) = coroutineScope {
        moving?.cancel()
        val (header, tabs) = gone to foot
        val (toHeader, toTabs) = if (isGone) 1f to footOut() else 0f to 0f
        if (header == toHeader && tabs == toTabs) return@coroutineScope
        val job = launch {
            animate(0f, 1f, animationSpec = tween(MOVE_MS)) { part, _ ->
                gone = lerp(header, toHeader, part)
                foot = lerp(tabs, toTabs, part)
            }
        }
        moving = job
        isMoving = true
        job.invokeOnCompletion { if (moving === job) isMoving = false }
    }

    /** Goes by [list] while it is on the page. */
    @Composable
    fun Follow(list: ScrollableState) = DisposableEffect(this, list) {
        val room = ScrollRoom.of(list)
        lists += room
        onDispose { lists -= room }
    }

    /** They stay as long as this is there and [isOn]. */
    @Composable
    fun Stay(isOn: Boolean = true) = DisposableEffect(this, isOn) {
        if (isOn) reasons++
        onDispose { if (isOn) reasons-- }
    }

    /** What a page with bars has once; [stays] where they never go. */
    @Composable
    fun Settle(stays: Boolean) {
        SideEffect { this.stays = stays }
        LaunchedEffect(this) { settle() }
    }

    fun save(): List<Float> = listOf(gone, foot, scrolled)

    private companion object {
        const val MOVE_MS = 240
    }
}

/** The bars of the page this is on; null where they stay. */
val LocalBarScroll = compositionLocalOf<BarScroll?> { null }

/** The state of a list the page's bars go by. */
@Composable
fun rememberBarList(): LazyListState = rememberLazyListState().also { LocalBarScroll.current?.Follow(it) }

private const val FAR = Int.MAX_VALUE

/** What there is of a list over and under what shows, in pixels; [FAR] where it isn't known but more than a screen's bars. */
private interface ScrollRoom {
    val above: Int
    val below: Int
    val isScrolling: Boolean

    companion object {
        fun of(state: ScrollableState): ScrollRoom = when (state) {
            is LazyListState -> Rows(state)
            is LazyGridState -> Grid(state)
            is ScrollState -> Page(state)
            else -> error("No list: $state")
        }
    }

    private class Rows(private val state: LazyListState) : ScrollRoom {
        override val above
            get() = state.layoutInfo.visibleItemsInfo.firstOrNull()?.run { if (index == 0) -offset else FAR } ?: 0
        override val below
            get() = state.layoutInfo.run {
                val last = visibleItemsInfo.lastOrNull() ?: return@run 0
                val foot = viewportEndOffset - afterContentPadding
                if (last.index == totalItemsCount - 1) last.offset + last.size - foot else FAR
            }
        override val isScrolling get() = state.isScrollInProgress
    }

    private class Grid(private val state: LazyGridState) : ScrollRoom {
        override val above
            get() = state.layoutInfo.visibleItemsInfo.firstOrNull()?.run { if (index == 0) -offset.y else FAR } ?: 0
        override val below
            get() = state.layoutInfo.run {
                val last = visibleItemsInfo.lastOrNull() ?: return@run 0
                if (last.index < totalItemsCount - 1) return@run FAR
                // The last row is as high as the highest in it
                val end = visibleItemsInfo.maxOf { if (it.row == last.row) it.offset.y + it.size.height else 0 }
                end - (viewportEndOffset - afterContentPadding)
            }
        override val isScrolling get() = state.isScrollInProgress
    }

    private class Page(private val state: ScrollState) : ScrollRoom {
        override val above get() = state.value
        override val below get() = state.maxValue - state.value
        override val isScrolling get() = state.isScrollInProgress
    }
}
