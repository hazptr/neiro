package neiro.look

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import neiro.look.cut.leanPx
import neiro.look.cut.panel
import neiro.look.cut.tone

/** How a look draws the bars where text will be. */
internal fun interface ArrivalPart {
    /** [bars] of one column with [alpha]. The chapters' [line] goes from where it starts to [foot]; null without chapters. */
    fun DrawScope.waits(bars: List<Rect>, line: Offset?, foot: Float, alpha: Float)
}

internal class MaterialArrival(private val bar: Color) : ArrivalPart {
    override fun DrawScope.waits(bars: List<Rect>, line: Offset?, foot: Float, alpha: Float) {
        val round = CornerRadius(6.dp.toPx())
        bars.forEach { drawRoundRect(bar, it.topLeft, it.size, round, alpha = alpha) }
    }
}

internal class LineArrival(private val colors: LookColors) : ArrivalPart {
    private val bar = lerp(colors.bg, colors.ink, 0.12f)

    override fun DrawScope.waits(bars: List<Rect>, line: Offset?, foot: Float, alpha: Float) {
        bars.forEach {
            val high = it.height / 2
            val at = it.topLeft + Offset(0f, high / 2)
            drawRoundRect(bar, at, Size(it.width, high), CornerRadius(high / 2), alpha = alpha)
        }
        if (line != null) drawLine(colors.rule, line, line.copy(y = foot), 1.5.dp.toPx(), alpha = alpha)
    }
}

internal class CutArrival(private val colors: LookColors) : ArrivalPart {
    private val panel = Path()

    override fun DrawScope.waits(bars: List<Rect>, line: Offset?, foot: Float, alpha: Float) = bars.forEach {
        panel.rewind()
        panel.panel(it.left, it.top, it.right, it.bottom, minOf(leanPx(it.height), it.width / 2))
        drawPath(panel, colors.tone, alpha)
    }
}
