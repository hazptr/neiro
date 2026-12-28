package neiro.look

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp

/**
 * A look's tick as one stroke [wide] through [start], [corner] and [end], in a square of 24. Drawn, not an icon, so that
 * it can come out of a line; one is for one thing, whose path it keeps.
 */
internal class Tick(
    private val start: Offset,
    private val corner: Offset,
    private val end: Offset,
    private val wide: Float,
    private val isRound: Boolean = true,
) {
    private val path = Path()
    private val piece = Path()
    private val measure by lazy { PathMeasure() }

    /** In the middle of the scope, [size] 24 dp by itself, as far as it has risen out of [base], if there is one. */
    fun DrawScope.draw(color: Color, seen: Float = 1f, risen: Float = 1f, base: Baseline? = null, scale: Float = 1f) {
        val unit = 1.dp.toPx() * scale
        fun at(point: Offset, from: Float?) = Offset(
            center.x + (lerp(from ?: point.x, point.x, risen) - 12) * unit,
            center.y + (lerp(if (from == null) point.y else base!!.y, point.y, risen) - 12) * unit,
        )
        path.rewind()
        at(start, base?.from).let { path.moveTo(it.x, it.y) }
        // The corner is as far along the line as along the tick
        at(corner, base?.let { it.from + (it.to - it.from) * CORNER }).let { path.lineTo(it.x, it.y) }
        at(end, base?.to).let { path.lineTo(it.x, it.y) }
        drawPath(path, color, seen, stroke(unit))
    }

    /** As a pen writes it, up to [part]. */
    fun DrawScope.trace(color: Color, part: Float) {
        val unit = 1.dp.toPx()
        fun at(point: Offset) = Offset(center.x + (point.x - 12) * unit, center.y + (point.y - 12) * unit)
        path.rewind()
        at(start).let { path.moveTo(it.x, it.y) }
        at(corner).let { path.lineTo(it.x, it.y) }
        at(end).let { path.lineTo(it.x, it.y) }
        measure.setPath(path, false)
        piece.rewind()
        measure.getSegment(0f, measure.length * part, piece)
        drawPath(piece, color, style = stroke(unit))
    }

    private fun stroke(unit: Float) = Stroke(
        width = wide * unit,
        cap = if (isRound) StrokeCap.Round else StrokeCap.Butt,
        join = if (isRound) StrokeJoin.Round else StrokeJoin.Miter,
    )

    /** What a tick rises out of: a line at [y] between two places, in a square of 24. */
    class Baseline(val from: Float, val to: Float, val y: Float)

    private companion object {
        const val CORNER = 0.36f
    }
}

/** On a cover that is picked: [tick] on a [disc] of 28 dp in its middle. */
internal fun DrawScope.pickedTick(tick: Tick, disc: Outline, ground: Color, color: Color, seen: Float) {
    val side = PICKED_DISC.toPx()
    translate((size.width - side) / 2, (size.height - side) / 2) { drawOutline(disc, ground, alpha = seen) }
    with(tick) { draw(color, seen, scale = 20f / 24) }
}

internal val PICKED_DISC = 28.dp
internal fun DrawScope.discSize() = Size(PICKED_DISC.toPx(), PICKED_DISC.toPx())
