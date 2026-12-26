package neiro.story

import kotlin.math.ceil

/**
 * The room beside the cover of a series' page, in pixels from the cover's top. A [banner] reaches that far down behind the
 * cover, less where the names need more; they keep [gap] from it.
 */
internal class HeaderRoom(private val cover: Int, private val banner: IntRange?, private val gap: Int) {

    /** What there is with the banner at its lowest. */
    val height: Int = cover - (banner?.let { it.last + gap } ?: 0)

    /** How far down the banner goes beside names [used] high: they end level with the cover. */
    fun under(used: Int): Int = banner?.let { (cover - gap - used).coerceIn(it) } ?: 0

    /** Where names [used] high start: in the middle of what the banner leaves. */
    fun top(used: Int): Int {
        val from = if (banner == null) 0 else under(used) + gap
        return from + ((cover - from - used) / 2).coerceAtLeast(0)
    }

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
