package neiro.look.line

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.unit.dp
import mihon.icons.custommaterialsymbols.CustomMaterialSymbols
import mihon.icons.custommaterialsymbols.line.Download
import neiro.look.DownloadMark
import neiro.look.LookColors
import neiro.look.LookMotion
import neiro.look.PickMark
import neiro.look.Tick
import neiro.look.discSize
import neiro.look.fromStart
import neiro.look.lookColors
import neiro.look.lookCoverShape
import neiro.look.overMark
import neiro.look.pickedTick
import neiro.look.shape

/** The line is drawn round it from the middle of its foot, both ways. */
@Composable
internal fun linePickedCover(draws: Boolean): PickMark {
    val colors = lookColors
    val disc = lookCoverShape(CircleShape)
    return remember(colors, disc, draws) {
        val rim by lazy(LazyThreadSafetyMode.NONE) { LineRim() }
        val tick by lazy(LazyThreadSafetyMode.NONE) { lineTick() }
        overMark(if (draws) LookMotion.DRAW_MS else 0) { seen, drawn ->
            val radius = (if (size.width < 64.dp.toPx()) 6.dp else 10.dp).toPx()
            with(rim) { draw(colors.accent, 3.dp.toPx(), radius, center.x, isUpwards = true, drawn, seen) }
            val under = disc.createOutline(discSize(), layoutDirection, this)
            pickedTick(tick, under, colors.accent, colors.onAccent, seen)
        }
    }
}

internal fun lineTick() = Tick(Offset(5f, 12f), Offset(10f, 17f), Offset(20f, 6f), wide = 2.2f)

/** The arrow stands on a line: that is the way it fills, and what bends up into the tick. */
internal class LineDownload(colors: LookColors) : DownloadMark(colors) {
    private val arrow = CustomMaterialSymbols.Line.Download.shape(first = true)
    private val foot = CustomMaterialSymbols.Line.Download.shape(first = false)
    private val tick = lineTick()
    private val base = Tick.Baseline(from = 2f, to = 22f, y = 20f)

    override fun DrawScope.none(color: Color) {
        shape(arrow, color)
        shape(foot, color)
    }

    override fun DrawScope.filled(share: Float, color: Color) {
        shape(arrow, color)
        val down = 20.dp.toPx() - center.y
        inset(left = 2.dp.toPx(), top = down, right = 2.dp.toPx(), bottom = -down) {
            fromStart {
                way(
                    if (share >
                        0f
                    ) {
                        share.coerceAtLeast(0.05f)
                    } else {
                        0f
                    },
                    center.y,
                    colors.accent,
                    colors.rule,
                    4.5.dp,
                )
            }
        }
    }

    override fun DrawScope.tick(part: Float, color: Color) {
        if (part < 1f) shape(arrow, color, alpha = 1 - part)
        with(tick) { draw(color, risen = part, base = base) }
    }
}
