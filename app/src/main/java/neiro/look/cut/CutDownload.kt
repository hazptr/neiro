package neiro.look.cut

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.dp
import mihon.icons.custommaterialsymbols.CustomMaterialSymbols
import mihon.icons.custommaterialsymbols.cut.Download
import neiro.look.DownloadMark
import neiro.look.LookColors
import neiro.look.Tick
import neiro.look.fromStart
import neiro.look.shape

internal fun cutTick() = Tick(Offset(4.6f, 12.6f), Offset(9.8f, 17.8f), Offset(19.4f, 6.6f), 3f, isRound = false)

/** The arrow stands on a bar, whose filled part leans; it bends up into the tick. */
internal class CutDownload(colors: LookColors) : DownloadMark(colors) {
    private val arrow = CustomMaterialSymbols.Cut.Download.shape(first = true)
    private val foot = CustomMaterialSymbols.Cut.Download.shape(first = false)
    private val tick = cutTick()
    private val base = Tick.Baseline(from = 1f, to = 23f, y = 20f)

    override fun DrawScope.none(color: Color) {
        shape(arrow, color)
        shape(foot, color)
    }

    override fun DrawScope.filled(share: Float, color: Color) {
        shape(arrow, color, down = -1.5f)
        val wide = 22.dp.toPx()
        val high = 6.dp.toPx()
        val lean = leanPx(high)
        fromStart {
            translate(left = 1.dp.toPx(), top = 17.dp.toPx()) {
                path.rewind()
                path.panel(0f, 0f, wide, high, lean)
                drawPath(path, colors.tone)
                if (share <= 0f) return@translate
                path.rewind()
                path.panel(0f, 0f, wide * share.coerceIn(LEAST, 1f), high, lean)
                drawPath(path, colors.accent)
            }
        }
    }

    override fun DrawScope.tick(part: Float, color: Color) {
        if (part < 1f) shape(arrow, color, alpha = 1 - part)
        with(tick) { draw(color, risen = part, base = base) }
    }

    private companion object {
        /** Else it would be all lean. */
        const val LEAST = 0.3f
    }
}
