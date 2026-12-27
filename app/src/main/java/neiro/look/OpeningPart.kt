package neiro.look

import androidx.compose.runtime.Stable
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope

/** How a look opens a series out of the list: what is drawn of either at one moment, 0 in the list and 1 on the page. */
@Stable
internal abstract class OpeningPart {

    /** Whether it is the app's own change of screens that opens a series without a cover, and goes back by a gesture. */
    open val isPartly: Boolean = false

    /** Whether [list] draws the list more than once. */
    open val hasListTwice: Boolean = false

    /** The same of [page]. */
    open val hasPageTwice: Boolean = false

    /**
     * What there is of the page at [p]. [drawContent] draws the page, at its final place, as often as it is called:
     * each time in a clip of its own.
     */
    abstract fun DrawScope.page(p: Float, places: OpeningPlaces, drawContent: DrawScope.() -> Unit)

    /** What is left of the list at [p]; the page lies over it. */
    abstract fun DrawScope.list(p: Float, places: OpeningPlaces, drawContent: DrawScope.() -> Unit)
}

/** Where things are on the screen that is drawn, in its pixels. */
internal class OpeningPlaces(
    /** The cover in the list, null without one. */
    val from: Rect?,
    /** The cover on the page. */
    val cover: Rect,
    /** The foot of the banner behind it, or where that would be. */
    val bannerFoot: Float,
    val hasBanner: Boolean,
    /** Whether the chapters stand beside the series. */
    val hasColumns: Boolean,
    /** The series'. */
    val color: Color,
)
