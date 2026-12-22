package neiro.library

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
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
 * A horizontal swipe goes to the view [neighbour] gives for its direction (1 the next, -1 the previous), the content
 * leaning along with the finger. A swipe towards no view is left alone, so the home screen's tabs take it.
 */
@Composable
internal fun Modifier.swipeViews(enabled: Boolean, neighbour: (Int) -> Long?, onSelect: (Long) -> Unit): Modifier {
    if (!enabled) return this
    val latestNeighbour by rememberUpdatedState(neighbour)
    val latestSelect by rememberUpdatedState(onSelect)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val scope = rememberCoroutineScope()
    val lean = remember { Animatable(0f) }
    return this
        .graphicsLayer { translationX = lean.value * LEAN }
        .pointerInput(rtl) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                var target: Long? = null
                var dragged = 0f
                val start = awaitHorizontalTouchSlopOrCancellation(down.id) { change, over ->
                    target = latestNeighbour(if ((over < 0) != rtl) 1 else -1)
                    if (target != null) {
                        change.consume()
                        dragged = over
                    }
                } ?: return@awaitEachGesture
                val forward = dragged < 0
                val velocity = VelocityTracker()
                velocity.addPointerInputChange(start)
                val finished = horizontalDrag(start.id) { change ->
                    velocity.addPointerInputChange(change)
                    dragged += change.positionChange().x
                    // Not past where it started: that way there may be no view
                    val shown = if (forward) dragged.coerceAtMost(0f) else dragged.coerceAtLeast(0f)
                    change.consume()
                    scope.launch { lean.snapTo(shown) }
                }
                val speed = velocity.calculateVelocity().x
                val fling = abs(speed) > FLING.toPx()
                val along = if (fling) (speed < 0) == forward else abs(dragged) > size.width * FAR
                if (finished && along && (dragged < 0) == forward) target?.let(latestSelect)
                scope.launch { lean.animateTo(0f) }
            }
        }
}

/** How much of the finger's way the content moves. */
private const val LEAN = 0.3f

/** The part of the width a slow swipe has to cover. */
private const val FAR = 0.25f

/** The speed, per second, from which a short swipe counts. */
private val FLING = 400.dp
