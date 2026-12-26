package neiro.story

import kotlin.math.ceil

/**
 * The room beside the cover of a series' page, in pixels from the cover's top: names start [from] there at the earliest,
 * under the menu or the banner's foot. [isLow]: they end level with the cover, as under a banner; else they stand in the middle.
 */
internal class HeaderRoom(private val cover: Int, private val from: Int, private val isLow: Boolean) {

    val height: Int = cover - from

    /** Where names [used] high start. */
    fun top(used: Int): Int = from + ((height - used) / if (isLow) 1 else 2).coerceAtLeast(0)

    /** Where the cover and names [used] high have both ended. */
    fun foot(used: Int): Int = maxOf(cover, top(used) + used)
}

/**
 * Which of [parts] go beside the cover, [used] of the [room] there being taken: each that still fits, so a small one may
 * go where a larger one before it didn't. They are heights; null for one that is too wide.
 */
internal fun besideCover(room: Int, used: Int, parts: List<Int?>): List<Boolean> {
    var left = room - used
    return parts.map { height ->
        val fits = height != null && height <= left
        if (fits) left -= height
        fits
    }
}

/** The sizes of a title: down to [floor] only for a word that has no room at [least]. */
internal class TitleSizes(val floor: Float, val least: Float, val normal: Float, val largest: Float) {

    /**
     * The largest size that [fits], over [normal] only where it [grows]; [least] for a title that fits at none, which is
     * then cut. [hasWords] is whether all its words fit on a line each.
     */
    fun fit(grows: Boolean, hasWords: (Float) -> Boolean, fits: (Float) -> Boolean): Float = when {
        fits(normal) -> if (grows) largest(normal, largest, fits) else normal
        fits(least) -> largest(least, normal, fits)
        !hasWords(least) && hasWords(floor) -> largest(floor, least, hasWords)
        else -> least
    }
}

/** The largest size from [from], which fits, to [to] that [fits], in steps of 1. */
private fun largest(from: Float, to: Float, fits: (Float) -> Boolean): Float {
    if (to <= from || fits(to)) return maxOf(from, to)
    var fitting = 0
    var tooLarge = ceil(to - from).toInt()
    while (tooLarge - fitting > 1) {
        val middle = (fitting + tooLarge) / 2
        if (fits(from + middle)) fitting = middle else tooLarge = middle
    }
    return from + fitting
}
