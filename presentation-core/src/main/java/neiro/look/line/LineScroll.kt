package neiro.look.line

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import neiro.look.ScrollSpots
import neiro.look.fromStart
import neiro.look.lookColors

/** The line down the side, swollen where the list is; held, all of it shows, with a bead at the reader's place. */
@Composable
internal fun lineScrollTrack(spots: () -> ScrollSpots): Modifier {
    val colors = lookColors
    return Modifier.drawBehind {
        fromStart {
            val at = spots()
            val cross = size.width - lerp(7.dp.toPx(), LINE_IN.toPx(), at.held)
            if (at.share > 0f) {
                restLine(at.first, at.last, cross, colors.rule.copy(alpha = colors.rule.alpha * at.share), true)
            }
            val thin = LineThin.toPx() / 2
            val peak = lerp(2.5.dp.toPx(), 8.dp.toPx(), at.held)
            val spread = lerp(16.dp.toPx(), 12.dp.toPx(), at.held)
            val thumb = Path().apply {
                line(at.top, at.top + at.height, cross, 1.5.dp.toPx(), vertical = true) {
                    swell(it, at.middle, thin, peak, spread)
                }
            }
            drawPath(thumb, colors.ink)
            val place = at.place ?: return@fromStart
            drawCircle(colors.bg, 6.5.dp.toPx() * at.share, Offset(cross, place))
            drawCircle(colors.accent, 4.5.dp.toPx() * at.share, Offset(cross, place))
        }
    }
}

/** A bead on a line of its own, out of the thumb. */
@Composable
internal fun lineScrollLabel(gap: () -> Float): Modifier {
    val colors = lookColors
    return Modifier.drawBehind {
        fromStart {
            val thin = LineThin.toPx() / 2
            val run = 14.dp.toPx()
            val bead =
                beadPath(0f, size.width, center.y, size.height, run, before = null, after = thin, overlap = 2.dp.toPx())
            // A rim, or it is lost on a dark cover
            drawPath(bead, colors.bg, style = Stroke(4.dp.toPx()))
            restLine(size.width + run, size.width + gap() - LINE_IN.toPx(), center.y, colors.ink)
            drawPath(bead, colors.ink)
        }
    }
}

/** How far from the side the line is while held. */
private val LINE_IN = 12.dp
