package neiro.scroll

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/**
 * A finger that holds the thumb of a scroller. It took it at [at], in pixels down the track; everything after goes by
 * how far the finger moves, so whatever its speed was or becomes, the thumb never jumps. The place on the track lets
 * go of the finger again after [hold] pixels.
 */
class Scrub(at: Float, private val hold: Float) {
    /** The thumb, from the start of the track. */
    var at: Float = at
        private set

    /** Where the thumb would be had it always gone along with the finger. */
    private var finger = at

    /** What the finger still has to go before the thumb leaves the place. */
    private var held = 0f

    /**
     * The finger moves by [by] at [speed], along a track [length] long with the reader's [place] on it; returns whether
     * the thumb caught on that just now.
     */
    fun move(by: Float, length: Float, speed: Float, place: Float?): Boolean {
        var way = by
        if (held > 0f && place != null) {
            // It may lie elsewhere by now: the list's length is an estimate until all of it was seen
            at = place
            val taken = minOf(held, abs(by))
            held -= taken
            way = if (by < 0) by + taken else by - taken
        } else {
            held = 0f
        }
        val from = finger + by - way
        finger += by
        if (way == 0f) return false
        val next = (at + way * if (speed < 1f) speed else pace(from, length, way > 0)).coerceIn(0f, length)
        val passes = place != null && if (next > at) place > at && place <= next else place < at && place >= next
        at = if (passes) place else next
        if (passes) held = hold
        return passes
    }

    /** At full speed they come together again: both are at the track's end at once. */
    private fun pace(finger: Float, length: Float, down: Boolean): Float {
        val left = if (down) length - at else at
        val room = if (down) length - finger else finger
        return if (room * MOST <= left) MOST else left / room
    }

    companion object {
        private const val MOST = 3f

        /** How fast the list goes with the finger [away] from where it took the thumb, slower at every [step]. */
        fun speed(away: Float, step: Float): Float = when {
            away < step -> 1f
            away < step * 2 -> 0.5f
            else -> 0.25f
        }

        /**
         * Where on a track [length] long the thumb is with the row that begins at [row] as the first one under [top],
         * in a list that scrolls by [range]; the pixels of the list count from its own top.
         */
        fun place(row: Int, top: Float, range: Int, length: Float): Float =
            if (range <= 0) 0f else ((row - top) / range).coerceIn(0f, 1f) * length
    }
}

/** How a finger that comes down takes the thumb. */
enum class Grip {
    /** At once. */
    FIRM,

    /** By going up or down: a row's button may lie there, which a tap is for. */
    LOOSE,
    NONE,
    ;

    companion object {
        /** [aside] from the side of the list, and [off] the thumb's top or foot. */
        fun of(aside: Dp, off: Dp): Grip = when {
            aside < 0.dp -> NONE
            aside <= 24.dp && off <= 8.dp -> FIRM
            aside <= 64.dp && off <= 28.dp -> LOOSE
            else -> NONE
        }
    }
}

/** Which changes of the label are felt: not those that follow each other too closely. */
class Ticks {
    private var last = 0L

    /** The label changes at [now], in milliseconds; whether to tick. */
    fun changed(now: Long): Boolean = (now - last >= APART).also { last = now }

    private companion object {
        const val APART = 80L
    }
}

/** The first of these rows, in their order, that is on screen under [top]: half of it, or [enough] of a tall one. */
inline fun <T> List<T>.firstShown(top: Int, enough: Int, start: (T) -> Int, size: (T) -> Int): T? {
    for (row in this) {
        val height = size(row)
        if (height > 0 && start(row) + height - top >= minOf((height + 1) / 2, enough)) return row
    }
    return null
}
