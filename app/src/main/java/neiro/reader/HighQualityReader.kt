package neiro.reader

import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.viewer.calculateChapterGap
import kotlin.math.abs

/** What the high quality reader decides the way the standard one does. */
object HighQualityReader {

    /** Whether a transition stands between two chapters, as in `viewerItems`. */
    fun showsTransition(from: ReaderChapter, to: ReaderChapter, always: Boolean): Boolean =
        always ||
            from.state !is ReaderChapter.State.Loaded ||
            to.state !is ReaderChapter.State.Loaded ||
            calculateChapterGap(to, from) > 0

    /**
     * The page of a strip at [x] and [y], fractions of the screen; null beside the pages and in the gap between two.
     * [scrollY] is how much of the first of the [pages] is above the screen; it, [height] and the pages' heights are in
     * pixels of the strip at [scale] 1. [offsetX] is how far the strip is moved sideways, in screens.
     */
    fun <T> stripPageAt(
        x: Float,
        y: Float,
        scale: Float,
        offsetX: Float,
        scrollY: Float,
        height: Int,
        pages: Sequence<T>,
        pageHeight: (T) -> Float,
        slotHeight: (T) -> Float,
    ): T? {
        if (scale <= 0f || abs((x - 0.5f) / scale - offsetX) > 0.5f) return null
        var left = scrollY + y * height / scale
        for (page in pages) {
            if (left < pageHeight(page)) return page
            left -= slotHeight(page)
            if (left < 0f) return null
        }
        return null
    }

    /** Whether [x], a fraction of the screen, is on the left page of a spread zoomed to [scale] and moved by [spreadX]. */
    fun isOnLeftPage(x: Float, scale: Float, spreadX: Float): Boolean = x < 0.5f + scale * spreadX

    /** The setting the reader crops by, one for paged modes and one for strips. */
    fun cropBorders(preferences: ReaderPreferences, isPaged: Boolean) =
        if (isPaged) preferences.cropBorders else preferences.cropBordersWebtoon
}
