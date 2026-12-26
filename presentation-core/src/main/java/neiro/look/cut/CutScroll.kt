package neiro.look.cut

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import neiro.look.ScrollSpots
import neiro.look.fromStart
import neiro.look.lookColors

/** A narrow panel, cut out of a tall one while held; its upper and lower side rise like a picture's long cut. */
@Composable
internal fun cutScrollTrack(spots: () -> ScrollSpots): Modifier {
    val colors = lookColors
    return Modifier.drawBehind {
        fromStart {
            val at = spots()
            val wide = lerp(6.dp.toPx(), 18.dp.toPx(), at.held)
            val right = size.width - lerp(4.dp.toPx(), 2.dp.toPx(), at.held)
            val left = right - wide
            val rise = wide * RISE

            fun piece(from: Float, to: Float, more: Float = 0f, over: Float = 0f) = Path().apply {
                moveTo(left - over, from - more + rise)
                lineTo(right, from - more)
                lineTo(right, to + more - rise)
                lineTo(left - over, to + more)
                close()
            }
            if (at.share > 0f) {
                val track = Size(wide, at.last - at.first)
                drawRect(colors.bg, Offset(left, at.first), track, alpha = at.share)
                drawRect(colors.tone, Offset(left, at.first), track, alpha = at.share)
                drawPath(piece(at.top, at.top + at.height, more = Gutter.toPx()), colors.bg, alpha = at.share)
            }
            drawPath(piece(at.top, at.top + at.height), colors.ink)
            val place = at.place ?: return@fromStart
            val half = 2.dp.toPx() + rise / 2
            val over = 6.dp.toPx()
            drawPath(piece(place - half, place + half, 2.dp.toPx(), over), colors.bg, alpha = at.share)
            drawPath(piece(place - half, place + half, 0f, over), colors.accent, alpha = at.share)
        }
    }
}

/** A panel of ink in a gutter, which a dark cover needs. */
@Composable
internal fun cutScrollLabel(): Modifier {
    val colors = lookColors
    return Modifier.drawWithCache {
        val lean = leanPx(size.height)
        val rim = Gutter.toPx() / 2
        val outer = Path().apply { panel(-rim * 2, -rim, size.width + rim * 2, size.height + rim, lean) }
        val inner = Path().apply { panel(0f, 0f, size.width, size.height, lean) }
        onDrawBehind {
            fromStart {
                drawPath(outer, colors.bg)
                drawPath(inner, colors.ink)
            }
        }
    }
}

private const val RISE = 0.3f
