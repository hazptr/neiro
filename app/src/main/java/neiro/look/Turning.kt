package neiro.look

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/**
 * [value], on its way there from the one before by [spec] and [mix]. For lists, where next to nothing ever changes: until
 * something does it costs no more than keeping it. Read it while drawing where that will do.
 */
@Composable
internal fun <T> rememberTurning(value: T, spec: FiniteAnimationSpec<Float>, mix: (T, T, Float) -> T): () -> T {
    val turning = remember { Turning(value, mix) }
    turning.turn(value)
    if (turning.count > 0) {
        LaunchedEffect(turning.count) {
            animate(0f, 1f, animationSpec = spec) { part, _ ->
                turning.part.floatValue =
                    part
            }
        }
    }
    return turning.now
}

/** [color], which fades into another. */
@Composable
internal fun turningColor(color: Color): Color = rememberTurning(color, lookMotion.swap, ::lerp)()

/** The ms since [isOn] last changed, up to [millis], infinite at rest. Read it while drawing. */
@Composable
internal fun rememberSince(isOn: Boolean, millis: Int): () -> Float {
    val since = remember { Since(isOn) }
    if (since.isOn != isOn) {
        since.isOn = isOn
        since.count++
    }
    if (since.count > 0) {
        LaunchedEffect(since.count) {
            var spent = 0f
            eachFrame {
                spent += it
                since.spent.floatValue = if (spent < millis) spent else Float.POSITIVE_INFINITY
                spent < millis
            }
        }
    }
    return since.now
}

private class Since(var isOn: Boolean) {
    var count = 0
    val spent = mutableFloatStateOf(Float.POSITIVE_INFINITY)
    val now: () -> Float = { spent.floatValue }
}

internal class Turning<T>(private var to: T, private val mix: (T, T, Float) -> T) {
    private var from = to
    val part = mutableFloatStateOf(1f)
    var count = 0
        private set

    val now: () -> T = { if (part.floatValue >= 1f) to else mix(from, to, part.floatValue) }

    /** Goes to [value] from where it is. */
    fun turn(value: T) {
        if (value == to) return
        Snapshot.withoutReadObservation {
            from = now()
            to = value
            part.floatValue = 0f
        }
        count++
    }
}
