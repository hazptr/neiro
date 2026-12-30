package neiro.scroll

import android.view.ViewConfiguration
import androidx.compose.animation.core.tween
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastFirstOrNull
import androidx.compose.ui.util.fastForEach
import androidx.compose.ui.util.fastMap
import androidx.compose.ui.util.fastMaxBy
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.launch
import neiro.look.LocalBarScroll
import neiro.look.LocalLookParts
import neiro.look.LocalTabFill
import tachiyomi.presentation.core.components.ThumbPosition
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * [content], a long list, with its scroller, in place of Mihon's thumb: the look draws it, a finger can take it while
 * the list moves, and it says where the list is by [labels]. The further the finger slides away from the side, the
 * finer it scrolls ([Scrub]). Always true, so Mihon's own after the call stays unused.
 */
@Composable
internal fun scroller(
    position: ThumbPosition,
    list: ScrollableState,
    labels: ScrollLabels?,
    thumbAllowed: () -> Boolean,
    padding: ScrollerPadding,
    modifier: Modifier,
    content: @Composable () -> Unit,
): Boolean {
    LocalBarScroll.current?.Follow(list)
    val density = LocalDensity.current
    val state = remember(position, density) { ScrollerState(position, list, density) }
    SideEffect {
        state.labels = labels
        state.padding = padding
    }
    val tab = LocalTabFill.current
    val fill = remember { tab?.takeList() }
    if (fill != null) LaunchedEffect(fill) { fill.run() }
    Layout(
        contents = listOf<@Composable () -> Unit>(
            content,
            { ScrollerOverlay(state, list, thumbAllowed, padding) },
        ),
        modifier = modifier.scrubs(state, list, padding),
    ) { (lists, overlay), constraints ->
        val room = constraints.maxHeight
        val part = if (fill == null) room else fill.height(room)
        if (part == null) return@Layout layout(constraints.maxWidth, room) {}
        val start = System.nanoTime()
        val placeables = lists.fastMap {
            it.measure(constraints.copy(minHeight = constraints.minHeight.coerceAtMost(part), maxHeight = part))
        }
        fill?.took(System.nanoTime() - start)
        val width = placeables.fastMaxBy { it.width }?.width ?: 0
        // At the top of its room, however little of it the list has yet
        val height = constraints.constrainHeight(placeables.fastMaxBy { it.height }?.height ?: 0)
        val over = overlay.fastMap { it.measure(Constraints.fixed(width, height)) }
        layout(width, height) {
            placeables.fastForEach { it.place(0, 0) }
            over.fastForEach { it.place(0, 0) }
        }
    }
    return true
}

/** On the list and all over it, so it sees a finger before a row does; one that isn't at the thumb is left alone. */
@Composable
private fun Modifier.scrubs(state: ScrollerState, list: ScrollableState, padding: ScrollerPadding): Modifier {
    val haptic = LocalHapticFeedback.current
    val direction = LocalLayoutDirection.current
    val scope = rememberCoroutineScope()
    return pointerInput(state, direction, padding.end) {
        val end = padding.end.toPx()
        fun aside(change: PointerInputChange): Float {
            val x = change.position.x
            return (if (direction == LayoutDirection.Ltr) size.width - x else x) - end
        }
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val taken = aside(down)
            val grip = state.gripAt(taken, down.position.y)
            if (grip == Grip.NONE) return@awaitEachGesture
            var last = down
            if (grip == Grip.FIRM) {
                down.consume()
            } else {
                last = awaitVertical(down) ?: return@awaitEachGesture
            }
            scope.launch { list.stopScroll(MutatePriority.UserInput) }
            state.grab(taken)
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.fastFirstOrNull { it.id == down.id } ?: break
                    change.consume()
                    if (change.changedToUpIgnoreConsumed()) break
                    val at = aside(change)
                    if (state.move(change.position.y - last.position.y, at, at - taken)) {
                        haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    }
                    last = change
                }
            } finally {
                state.release()
            }
        }
    }
}

/** Waits for the finger to go up or down; null when it goes sideways or is lifted. */
private suspend fun AwaitPointerEventScope.awaitVertical(down: PointerInputChange): PointerInputChange? {
    while (true) {
        val change = awaitPointerEvent(PointerEventPass.Initial).changes.fastFirstOrNull { it.id == down.id }
        if (change == null || change.changedToUpIgnoreConsumed()) return null
        val way = change.position - down.position
        val far = maxOf(abs(way.x), abs(way.y)) > viewConfiguration.touchSlop
        if (far && abs(way.x) > abs(way.y)) return null
        if (far) return change.also { it.consume() }
    }
}

@Composable
private fun ScrollerOverlay(
    state: ScrollerState,
    list: ScrollableState,
    thumbAllowed: () -> Boolean,
    padding: ScrollerPadding,
) {
    val scrolled = remember(state) {
        MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    }
    ScrollerEffects(state, scrolled, thumbAllowed)
    val isResting by remember(state) { derivedStateOf { state.isResting } }
    val hasLabel by remember(state) { derivedStateOf { state.said.value > 0f } }
    val track = LocalLookParts.current.scrollTrack(state::spots)
    Layout(
        contents = listOf<@Composable () -> Unit>(
            { Spacer(Modifier.graphicsLayer { alpha = max(state.shown.value, state.grown.value) }.then(track)) },
            {
                if (isResting) {
                    // No more of the side than Mihon's thumb keeps from the system's back gesture
                    val width = if (list is LazyListState) 28.dp else 12.dp
                    Spacer(Modifier.size(width, ScrollerState.THUMB).systemGestureExclusion())
                }
            },
            { if (hasLabel) ScrollLabel(state) },
        ),
    ) { (track, rest, label), constraints ->
        val (width, height) = constraints.maxWidth to constraints.maxHeight
        val strip = track.first().measure(Constraints.fixed(STRIP.roundToPx().coerceAtMost(width), height))
        val loose = Constraints(maxWidth = width, maxHeight = height)
        val still = rest.firstOrNull()?.measure(loose)
        val said = label.firstOrNull()?.measure(loose.copy(maxWidth = (width * WIDEST).roundToInt()))
        layout(width, height) {
            // Read while placing, so scrolling composes nothing
            val top = state.update(height) { scrolled.tryEmit(Unit) } ?: return@layout
            val end = width - padding.end.roundToPx()
            strip.placeRelative(end - strip.width, 0)
            still?.placeRelative(end - still.width, top.roundToInt())
            if (said != null) {
                // Beside the finger as that slides away, not under it
                val gap = max(BESIDE.toPx(), state.aside + FINGER.toPx())
                val x = (end - gap - said.width).coerceAtLeast(8.dp.toPx())
                val lowest = (state.trackBottom - said.height).coerceAtLeast(state.trackTop)
                state.labelGap = end - x - said.width
                said.placeRelative(
                    x.roundToInt(),
                    (top + (ScrollerState.THUMB.toPx() - said.height) / 2).coerceIn(
                        state.trackTop,
                        lowest,
                    ).roundToInt(),
                )
            }
        }
    }
}

/** The first at once, then the latest [by] apart. Unlike `sample` it doesn't tick at rest, which each list there is would. */
fun Flow<Unit>.spaced(by: Duration): Flow<Unit> = conflate().transform {
    emit(it)
    delay(by)
}

@Composable
private fun ScrollerEffects(state: ScrollerState, scrolled: MutableSharedFlow<Unit>, thumbAllowed: () -> Boolean) {
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(state, scrolled) {
        val fade = tween<Float>(ViewConfiguration.getScrollBarFadeDuration())
        scrolled.spaced(0.1.seconds).collectLatest {
            if (thumbAllowed()) {
                state.shown.snapTo(1f)
                snapshotFlow { state.isHeld }.first { !it }
                delay(SHOWN)
            }
            state.shown.animateTo(0f, fade)
        }
    }
    LaunchedEffect(state) {
        snapshotFlow { state.goal }.collect { goal -> if (goal != null) state.scrollTo(goal) }
    }
    LaunchedEffect(state, state.isHeld) {
        if (!state.isHeld) {
            launch { state.said.animateTo(0f, ScrollerState.GOES) }
            state.grown.animateTo(0f, ScrollerState.GOES)
            return@LaunchedEffect
        }
        scrolled.tryEmit(Unit)
        launch { state.grown.animateTo(1f, ScrollerState.COMES) }
        state.hasWords = false
        launch {
            snapshotFlow { state.hasWords }.collectLatest {
                state.said.animateTo(if (it) 1f else 0f, if (it) ScrollerState.COMES else ScrollerState.GOES)
            }
        }
        val ticks = Ticks()
        snapshotFlow(state::words).collect { words ->
            if (words != null && state.hasWords && ticks.changed(System.currentTimeMillis())) {
                haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
            }
            if (words != null) state.label = words
            state.hasWords = words != null
        }
    }
}

/** Grows out of the thumb's side. */
@Composable
private fun ScrollLabel(state: ScrollerState) {
    val label = state.label ?: return
    val parts = LocalLookParts.current
    val style = parts.scrollStyle(label)
    val side = TransformOrigin(if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1f else 0f, 0.5f)
    Box(
        modifier = Modifier
            .graphicsLayer {
                val said = state.said.value
                alpha = said.coerceIn(0f, 1f)
                scaleX = 0.6f + 0.4f * said
                scaleY = scaleX
                transformOrigin = side
            }
            .then(parts.scrollLabel(state::labelGap))
            .padding(style.padding)
            .widthIn(min = 24.dp)
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = style.color,
            style = style.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The width a look has for the thumb, the track and the mark. */
private val STRIP = 48.dp

/** From the end side to the label, and from the finger to it. */
private val BESIDE = 56.dp
private val FINGER = 36.dp
private const val WIDEST = 0.55f
private val SHOWN = 2.seconds
