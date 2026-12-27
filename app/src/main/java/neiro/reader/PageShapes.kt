package neiro.reader

import kotlin.math.abs

/** What a series' pages are made for, by their sizes. */
enum class PageShape {
    /** Pieces of one long strip. */
    STRIP,

    /** Pages of a book. */
    PAGES,

    /** Could be either: pages the size of a strip's pieces, or no two alike. */
    UNSURE,
}

/** In pixels. */
data class PageSize(val width: Int, val height: Int) {
    val ratio: Double get() = height.toDouble() / width
}

/**
 * Tells a strip from pages. A strip is cut into pieces of one width that are very tall or all of another height; pages
 * have the shape of a book's, whatever their size. The limits come from measured chapters of all kinds.
 */
object PageShapes {

    /**
     * The [pages] of a chapter worth measuring when it opens on the one [at], those the reader loads first in front.
     * The first and the last are left out, often a cover, credits or a strip's rest.
     */
    fun <T> toMeasure(pages: List<T>, at: Int): List<T> {
        val inner = if (pages.size > SHORT) 1..<pages.lastIndex else pages.indices
        val (before, after) = inner.partition { it < at }
        return (after + before.asReversed()).take(MOST).map(pages::get)
    }

    /**
     * The shape of pages of these [sizes], in the order they came in. Null when they don't tell yet; when they are [all]
     * there is, only when that is too few to say anything of the series.
     */
    fun of(sizes: List<PageSize>, all: Boolean): PageShape? {
        if (all && sizes.singleOrNull()?.let { it.ratio >= ONE_PIECE } == true) return PageShape.STRIP
        val alike = sizes.map { page -> sizes.filter { abs(it.width - page.width) <= 1 } }.maxByOrNull { it.size }
            .orEmpty()
        val isOneWidth = alike.size >= (if (all) 2 else 3) && alike.size * 2 > sizes.size
        // Without double pages, which some sites shrink to the width of the others
        val heights = alike.filter(::isUpright).map(PageSize::height)
        if (isOneWidth) {
            if (median(alike.map(PageSize::ratio)) >= TALL) return PageShape.STRIP
            // One page of another height can be a cover
            if (heights.size > 3 && isUneven(heights - heights.maxBy { abs(it - median(heights)) })) {
                return PageShape.STRIP
            }
            if (kinds(alike.map(PageSize::height)) >= MANY_KINDS) return PageShape.STRIP
        }
        val upright = sizes.filter(::isUpright)
        if (upright.size < (if (all) 2 else ENOUGH)) return null
        if (!all && isOneWidth && isUneven(heights)) return null
        if (upright.count { it.ratio in BOOK } * 5 >= upright.size * 4) return PageShape.PAGES
        val isCutEvenly = upright.all { it in alike && it.ratio >= BOOK.endExclusive && it.height - heights.min() <= 2 }
        return when {
            isCutEvenly -> PageShape.STRIP
            all && sizes.size >= ENOUGH -> PageShape.UNSURE
            else -> null
        }
    }

    private fun isUpright(page: PageSize) = page.ratio > 1.05

    private fun isUneven(heights: List<Int>) = heights.max() - heights.min() > 0.2 * median(heights)

    /** How many different [heights] there are, near ones as one. */
    private fun kinds(heights: List<Int>) =
        1 + heights.sorted().zipWithNext().count { (low, high) -> high > low * 1.05 }

    private fun median(values: List<Number>): Double {
        val sorted = values.map(Number::toDouble).sorted()
        return (sorted[(sorted.size - 1) / 2] + sorted[sorted.size / 2]) / 2
    }

    /** A chapter of no more pages is measured whole. */
    private const val SHORT = 4
    private const val MOST = 10

    /** Pages it takes to say what isn't plain. */
    private const val ENOUGH = 5
    private const val MANY_KINDS = 5

    /** Height by width: a chapter that is one image, a piece no page is as tall as, and what pages have. */
    private const val ONE_PIECE = 3.0
    private const val TALL = 1.75
    private val BOOK = 1.28..<1.595
}
