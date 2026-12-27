package neiro.look

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import neiro.look.cut.leanPx
import neiro.look.cut.longCut
import neiro.look.cut.panel
import neiro.look.cut.tone
import neiro.look.line.headerLine

/** How a look has bars where text will be, and the edge going down that turns them into it. */
internal interface ArrivalPart {
    /** In how many milliseconds the edge goes two thirds of its way. */
    val pace: Float

    /** How far over the edge, on a column [width] wide, not everything is there yet. */
    fun Density.reach(width: Float): Float = 0f

    /** [bars] and the ground they are on, from [edge] down. */
    fun DrawScope.waits(edge: Float, bars: ArrivalBars)
}

/** The bars of one column, in its pixels at its top. */
internal class ArrivalBars(
    val bars: List<Rect>,
    /** Where its edge starts, and where the screen ends. */
    val top: Float,
    val foot: Float,
    /** How far the edge still has to go. */
    val way: Float,
    /** Where the chapters' line stands and from where on, null without chapters. */
    val line: Offset?,
    /** The series'. */
    val color: Color,
)

internal class MaterialArrival(private val ground: Color, private val bar: Color) : ArrivalPart {
    override val pace = 90f
    override fun Density.reach(width: Float) = SOFT.toPx()

    override fun DrawScope.waits(edge: Float, bars: ArrivalBars) {
        // The names' upper edge may reach over the picture's, which has all but faded there
        val top = bars.top - 8.dp.toPx()
        fun fading(color: Color) =
            Brush.verticalGradient(listOf(color.copy(alpha = 0f), color), startY = edge - SOFT.toPx(), endY = edge)
        val from = maxOf(top, edge - SOFT.toPx())
        drawRect(fading(ground), Offset(0f, from), Size(size.width, (bars.foot - from).coerceAtLeast(0f)))
        val fill = fading(bar)
        val round = CornerRadius(6.dp.toPx())
        bars.bars.forEach { if (it.bottom > from) drawRoundRect(fill, it.topLeft, it.size, round) }
    }

    private companion object {
        val SOFT = 96.dp
    }
}

/** The line that opened the page goes on down and writes it. */
internal class LineArrival(private val colors: LookColors) : ArrivalPart {
    private val bar = lerp(colors.bg, colors.ink, 0.12f)
    override val pace = 70f

    override fun DrawScope.waits(edge: Float, bars: ArrivalBars) {
        clipRect(top = edge, bottom = maxOf(edge, bars.foot)) {
            drawRect(colors.bg, Offset(0f, edge), Size(size.width, (bars.foot - edge).coerceAtLeast(0f)))
            bars.bars.forEach {
                val high = it.height / 2
                drawRoundRect(bar, it.topLeft + Offset(0f, high / 2), Size(it.width, high), CornerRadius(high / 2))
            }
            bars.line?.let { drawLine(colors.rule, it, it.copy(y = bars.foot), 1.5.dp.toPx()) }
        }
        if (edge == bars.top) return
        val alpha = (bars.way / 24.dp.toPx()).coerceIn(0f, 1f)
        headerLine(
            color = bars.color.copy(alpha = alpha),
            rule = colors.rule.copy(alpha = colors.rule.alpha * alpha),
            centre = bars.line?.x ?: 0f,
            cy = edge,
            peak = 3.dp.toPx(),
            spread = 28.dp.toPx(),
        )
    }
}

/** A second cut, like that of the picture, takes the empty page away. */
internal class CutArrival(private val colors: LookColors) : ArrivalPart {
    private val panel = Path()
    override val pace = 55f
    override fun Density.reach(width: Float) = longCut(width.toDp()).toPx()

    override fun DrawScope.waits(edge: Float, bars: ArrivalBars) {
        val page = Path().apply {
            moveTo(0f, edge)
            lineTo(size.width, edge - reach(size.width))
            lineTo(size.width, maxOf(edge, bars.foot))
            lineTo(0f, maxOf(edge, bars.foot))
            close()
        }
        drawPath(page, colors.bg)
        clipPath(page) {
            bars.bars.forEach {
                panel.rewind()
                panel.panel(it.left, it.top, it.right, it.bottom, minOf(leanPx(it.height), it.width / 2))
                drawPath(panel, colors.tone)
            }
        }
    }
}
