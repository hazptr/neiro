package neiro.look

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.util.lerp

/**
 * How the bar at a wide window's side is written: its [place]s, and the library's [view]s with a [count]. [here] is the
 * library's own name while a view of it has the mark, the [marked] colours are on the mark.
 */
@Immutable
internal data class SideStyle(
    val place: TextStyle,
    val view: TextStyle,
    val count: TextStyle,
    val placeColor: Color,
    val here: Color,
    val viewColor: Color,
    val marked: Color,
    val markedCount: Color,
    val markedNew: Color,
)

/** The row the mark is on, from [top] to [foot], and what it may not leave, [low] to [high]. In pixels from the bar's top. */
@Immutable
internal data class SideSpot(val top: Float, val foot: Float, val low: Float, val high: Float) {
    val middle: Float get() = (top + foot) / 2

    fun toward(other: SideSpot, part: Float) = SideSpot(
        lerp(top, other.top, part),
        lerp(foot, other.foot, part),
        lerp(low, other.low, part),
        lerp(high, other.high, part),
    )
}

/** Where the mark is, null when its row is scrolled away, and what the screen's edge takes of the bar's start. */
@Immutable
internal class SideSpots(val mark: SideSpot?, val inset: Float)

/** Draws the mark within what it may not leave. */
internal inline fun DrawScope.onSpot(spots: SideSpots, over: Float = 0f, draw: DrawScope.(SideSpot) -> Unit) {
    val at = spots.mark ?: return
    if (at.high > at.low) clipRect(-over, at.low, size.width + over, at.high) { draw(at) }
}
