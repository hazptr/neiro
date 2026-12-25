package neiro.look

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sqrt

/** The widths of a bar's tabs at rest: the one [picked], and without its name when that leaves the others too little. */
internal data class TabWidths(val picked: Dp, val named: Boolean) {

    companion object {
        /** A finger's width, or nearly, for a tab that isn't shown. */
        private val LEAST = 36.dp

        /** [icon] with the space at its sides; [name] is null without one. */
        fun of(room: Dp, count: Int, icon: Dp, name: Dp?): TabWidths {
            val others = LEAST * (count - 1)
            val share = room / count.coerceAtLeast(1)
            if (count == 1) return TabWidths(room, name != null)
            if (name != null && room - icon - name >= others) return TabWidths(maxOf(icon + name, share), true)
            return TabWidths(minOf(icon, share * 1.3f).coerceAtLeast(share), false)
        }
    }
}

/**
 * Where a bar's tabs and its mark are at one moment, in pixels from the start. [values]: the tabs' widths, how much of
 * each name is open, and the mark's start, end and how far a finger holds it, 0 to 1.
 */
internal class BarSpots(val values: FloatArray, val room: Float, val icon: Float) {
    val count: Int get() = (values.size - 3) / 2
    val from: Float get() = values[count * 2].coerceIn(0f, room - icon)
    val to: Float get() = values[count * 2 + 1].coerceIn(from + icon, room)
    val held: Float get() = values[count * 2 + 2]

    fun width(index: Int): Float = values[index]

    fun name(index: Int): Float = values[count + index]

    fun start(index: Int): Float {
        var sum = 0f
        for (i in 0 until index) sum += values[i]
        return sum
    }

    /** Where the icon of a tab starts; its name follows. */
    fun content(index: Int): Float = start(index) + (width(index) - icon - name(index)) / 2

    /** How much of what goes from [start] to [end] the mark is under. */
    fun covered(start: Float, end: Float): Float =
        if (end <= start) 0f else ((minOf(end, to) - maxOf(start, from)) / (end - start)).coerceIn(0f, 1f)
}

/** A bar [room] wide at rest: how wide each tab is as the one shown, [picked], and its name, 0 where it has none. */
internal class BarSizes(
    val room: Float,
    val icon: Float,
    private val picked: FloatArray,
    private val names: FloatArray,
) {
    val count: Int get() = picked.size

    fun name(index: Int): Float = names[index]

    private fun width(index: Int, shown: Int): Float =
        if (index == shown) picked[shown] else (room - picked[shown]) / (count - 1)

    /** The mark at tab [at] and the tabs with [open] as the one shown; both can be between two. */
    fun place(at: Float, open: Float = at, held: Boolean = false): BarSpots {
        val values = FloatArray(count * 2 + 3)
        val shown = open.toInt()
        for (i in 0 until count) {
            values[i] = lerp(width(i, shown), width(i, (shown + 1).coerceAtMost(count - 1)), open - shown)
            values[count + i] = names[i] * (1 - abs(i - open)).coerceAtLeast(0f)
        }
        val spots = BarSpots(values, room, icon)
        val tab = at.toInt()
        val next = (tab + 1).coerceAtMost(count - 1)
        val part = at - tab
        // Longest halfway
        val ahead = STRETCH * 4 * part * (1 - part)
        values[count * 2] = lerp(spots.start(tab), spots.start(next), part - ahead)
        values[count * 2 + 1] = lerp(spots.start(tab + 1), spots.start(next + 1), part + ahead)
        values[count * 2 + 2] = if (held) 1f else 0f
        return spots
    }

    /** Where a finger at [x] is among the tabs with [shown] open: the nearest whole number is the tab under it. */
    fun at(x: Float, shown: Int): Float {
        var start = 0f
        for (i in 0 until count) {
            val width = width(i, shown)
            if (x < start + width || i == count - 1) return (i + (x - start) / width - 0.5f).coerceIn(0f, count - 1f)
            start += width
        }
        return 0f
    }
}

/** What moves the mark directly. */
internal enum class BarPull { SWIPE, FINGER }

/** Where the bar is going: see [BarSizes.place]. */
internal data class BarGoal(val sizes: BarSizes, val at: Float, val open: Float, val pull: BarPull? = null) {
    fun place(): BarSpots = sizes.place(at, open, held = pull == BarPull.FINGER)
}

/**
 * Moves the bar to its goal. What pulls the mark is followed exactly; any other change leaves the bar where it is, off
 * its goal, and springs take up the difference. So nothing jumps, whatever comes in between.
 */
@Stable
internal class BarMotion(private var goal: BarGoal) {
    var spots by mutableStateOf(goal.place())
        private set

    private var target = spots.values
    private val size = target.size
    private val off = FloatArray(size)
    private val speed = FloatArray(size)
    private val stiffness = FloatArray(size) { WIDTH }

    /** The speed of the finger that holds the mark's two ends. */
    private val flung = FloatArray(2)
    private val fromAt = size - 3
    private val toAt = size - 2

    suspend fun run(goal: () -> BarGoal) {
        val scale = currentCoroutineContext()[MotionDurationScale]
        while (true) {
            snapshotFlow(goal).first { it != this.goal }
            var last = 0L
            do {
                val moves = withFrameNanos { now ->
                    // The page opening holds frames up: go on from there then, not from where it would have been
                    val seconds = if (last == 0L) FRAME else ((now - last) / 1e9f).coerceAtMost(FRAME * 2)
                    last = now
                    step(goal(), seconds / (scale?.scaleFactor ?: 1f))
                }
            } while (moves)
        }
    }

    /** Goes on for [seconds], endless with animations off; returns whether there is more to do. */
    fun step(to: BarGoal, seconds: Float): Boolean {
        val next = to.place().values
        if (to != goal && (to.pull == null || to.pull != goal.pull)) {
            for (i in 0 until size) off[i] += target[i] - next[i]
            val forward = off[fromAt] + off[toAt] < 0
            stiffness[fromAt] = if (forward) TRAILING else LEADING
            stiffness[toAt] = if (forward) LEADING else TRAILING
        } else if (to.pull == BarPull.FINGER) {
            // Let go, it keeps the finger's speed
            for (i in fromAt..toAt) flung[i - fromAt] = (next[i] - target[i]) / seconds
        }
        if (to.pull == null && goal.pull == BarPull.FINGER) for (i in 0..1) speed[fromAt + i] += flung[i]
        if (to.pull != BarPull.FINGER) flung.fill(0f)
        goal = to
        target = next
        if (seconds.isFinite()) spring(seconds)
        val rests = seconds.isInfinite() || off.indices.all { abs(off[it]) < 0.2f && abs(speed[it]) < 5f }
        if (rests) {
            off.fill(0f)
            speed.fill(0f)
        }
        spots = BarSpots(FloatArray(size) { target[it] + off[it] }, to.sizes.room, to.sizes.icon)
        return !rests || to.pull != null
    }

    private fun spring(seconds: Float) {
        val steps = ceil(seconds / 0.004f).toInt()
        val time = seconds / steps
        for (i in 0 until size) {
            // Only the mark bounces: a width that did would cut its name
            val damping = 2 * sqrt(stiffness[i]) * if (i == fromAt || i == toAt) BOUNCE else 1f
            repeat(steps) {
                speed[i] -= (stiffness[i] * off[i] + damping * speed[i]) * time
                off[i] += speed[i] * time
            }
        }
    }
}

private const val FRAME = 1 / 60f

/** How far the mark's ends run apart halfway between two tabs that a finger moves it between, as a share of the way. */
private const val STRETCH = 0.15f
private const val LEADING = 800f
private const val TRAILING = 320f
private const val WIDTH = 450f
private const val BOUNCE = 0.78f
