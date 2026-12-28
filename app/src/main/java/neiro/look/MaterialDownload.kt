package neiro.look

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import mihon.icons.custommaterialsymbols.CustomMaterialSymbols
import mihon.icons.custommaterialsymbols.rounded.DownloadArrow
import mihon.icons.custommaterialsymbols.rounded.DownloadCircle

/** A plain ring round the arrow. */
internal class MaterialDownload(colors: LookColors) : DownloadMark(colors) {
    private val arrow = CustomMaterialSymbols.Rounded.DownloadArrow.shape(first = true)
    private val inCircle = listOf(true, false).map { CustomMaterialSymbols.Rounded.DownloadCircle.shape(it) }
    private val tick = MaterialParts.tick()

    override fun DrawScope.none(color: Color) = inCircle.forEach { shape(it, color, side = SIDE) }

    override fun DrawScope.filled(share: Float, color: Color) {
        shape(arrow, color, side = SIDE)
        ring(color, share)
    }

    private fun DrawScope.ring(color: Color, share: Float, alpha: Float = 1f) {
        val stroke = 2.5.dp.toPx()
        val radius = 10.dp.toPx() - stroke / 2
        drawCircle(color, radius, alpha = TRACK * alpha, style = Stroke(stroke))
        if (share <= 0f) return
        val corner = Offset(center.x - radius, center.y - radius)
        val round = Stroke(stroke, cap = StrokeCap.Round)
        drawArc(colors.accent, -90f, 360f * share, false, corner, Size(radius * 2, radius * 2), alpha, round)
    }

    override fun DrawScope.tick(part: Float, color: Color) {
        if (part < 1f) ring(color, share = 1f, alpha = 1 - part)
        with(tick) { if (part < 1f) trace(color, part) else draw(color) }
    }

    private companion object {
        const val SIDE = 960f
        const val TRACK = 0.25f
    }
}
