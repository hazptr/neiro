package neiro.look.line

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import neiro.look.LookMotion
import neiro.look.Reveal
import neiro.look.doneOf

// How the line is drawn round or across what opens, and stays there

/** Uncovers what opens from the side [from] is at, with corners of [shape] at the edge that moves. */
class LineUncover(private val shape: CornerBasedShape, private val from: () -> TransformOrigin) : Reveal {
    override val millis = LookMotion.UNCOVER_MS

    private val cover = Path()

    override fun ContentDrawScope.draw(spent: Float) {
        if (spent >= millis) return drawContent()
        val content = this
        val radius = shape.topStart.toPx(size, this).coerceAtMost(size.minDimension / 2)
        val open = size.height * doneOf(spent, millis)
        // Past its sides, for the shadow
        val over = SHADOW.toPx()
        cover.rewind()
        cover.addRoundRect(RoundRect(0f, 0f, size.width, open, CornerRadius(radius.coerceAtMost(open / 2))))
        cover.addRect(Rect(-over, -over, size.width + over, (open - radius).coerceAtLeast(0f)))
        if (from().pivotFractionY > 0.5f) {
            cover.transform(
                Matrix().apply {
                    translate(y = size.height)
                    scale(y = -1f)
                },
            )
        }
        clipPath(cover) { content.drawContent() }
    }

    private companion object {
        val SHADOW = 24.dp
    }
}

/** Runs from [from] both ways round what opens, which is uncovered from that side on. */
class LineRound(
    private val shape: CornerBasedShape,
    private val color: Color,
    private val from: () -> TransformOrigin,
) : Reveal {
    override val millis = LookMotion.DRAW_MS

    private val cover = Path()
    private val rim = LineRim()

    override fun ContentDrawScope.draw(spent: Float) {
        val origin = from()
        val content = this
        val isUpwards = origin.pivotFractionY > 0.5f
        val radius = shape.topStart.toPx(size, this).coerceAtMost(size.minDimension / 2)
        val open = size.height * doneOf(spent, LookMotion.UNCOVER_MS)
        cover.rewind()
        val top = if (isUpwards) size.height - open else 0f
        cover.addRoundRect(RoundRect(0f, top, size.width, top + open, CornerRadius(radius.coerceAtMost(open / 2))))
        clipPath(cover) { content.drawContent() }

        with(rim) {
            draw(color, LineThin.toPx(), radius, origin.pivotFractionX * size.width, isUpwards, doneOf(spent, millis))
        }
    }
}

/** The line round the inside of something, drawn from a place at its top or foot both ways round. */
class LineRim {
    private val rim = Path()
    private val piece = Path()
    private val measure = PathMeasure()
    private var rimSize = Size.Unspecified
    private var rimStart = Float.NaN

    /** [wide], with corners of [radius], [part] of the way round from [at] on. */
    fun DrawScope.draw(
        color: Color,
        wide: Float,
        radius: Float,
        at: Float,
        isUpwards: Boolean,
        part: Float,
        alpha: Float = 1f,
    ) {
        val stroke = Stroke(wide)
        layRim(at, radius, wide / 2)
        scale(1f, if (isUpwards) -1f else 1f) {
            if (part >= 1f) return@scale drawPath(rim, color, alpha, stroke)
            val length = measure.length
            val way = length / 2 * part
            piece.rewind()
            measure.getSegment(0f, way, piece)
            measure.getSegment(length - way, length, piece)
            drawPath(piece, color, alpha, stroke)
        }
    }

    private fun DrawScope.layRim(at: Float, radius: Float, inset: Float) {
        if (size == rimSize && at == rimStart) return
        rimSize = size
        rimStart = at
        val (right, bottom) = size.width - inset to size.height - inset
        val round = 2 * (radius - inset).coerceAtLeast(0f)
        val start = at.coerceIn(inset + round / 2, right - round / 2)
        rim.rewind()
        rim.moveTo(start, inset)
        rim.arcTo(Rect(right - round, inset, right, inset + round), -90f, 90f, false)
        rim.arcTo(Rect(right - round, bottom - round, right, bottom), 0f, 90f, false)
        rim.arcTo(Rect(inset, bottom - round, inset + round, bottom), 90f, 90f, false)
        rim.arcTo(Rect(inset, inset, inset + round, inset + round), 180f, 90f, false)
        rim.close()
        measure.setPath(rim, false)
    }
}

/**
 * Runs from the middle out to both sides at [cross], where there is none while that is NaN. It swells there on its way,
 * [spread] wide, and [stays] so or lies flat in the end.
 */
class LineAcross(
    override val millis: Int,
    private val color: Color,
    private val spread: Dp,
    private val peak: Dp,
    private val stays: Boolean,
    private val cross: DrawScope.() -> Float,
) : Reveal {
    private val path = Path()

    override fun ContentDrawScope.draw(spent: Float) {
        drawContent()
        val y = cross()
        if (y.isNaN()) return
        val out = doneOf(spent, millis)
        val high = if (stays) (out * 2).coerceAtMost(1f) else 4 * out * (1 - out)
        val centre = size.width / 2
        val thin = LineThin.toPx() / 2
        val half = lerp(thin, peak.toPx() / 2, high)
        path.rewind()
        path.line(centre * (1 - out), centre * (1 + out), y, 3.dp.toPx()) {
            swell(it, centre, thin, half, spread.toPx())
        }
        drawPath(path, color)
    }
}
