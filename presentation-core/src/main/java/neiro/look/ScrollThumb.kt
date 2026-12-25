package neiro.look

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp

/**
 * Where a scroller's thumb is at one moment, in pixels from the top: [height] high from [top], on a track from [first]
 * to [last]. It is [held] by a finger, 0 to 1 and for a moment a little past either. The reader's [place] is where the
 * thumb's middle is once the list is there, null for none.
 */
class ScrollSpots(
    val top: Float,
    val height: Float,
    val held: Float,
    val first: Float,
    val last: Float,
    val place: Float?,
) {
    val middle: Float get() = top + height / 2

    /** [held] for what can't be more than there. */
    val share: Float get() = held.coerceIn(0f, 1f)
}

/** The label beside a held scroller; [padding] is round its text. */
@Immutable
class ScrollStyle(val text: TextStyle, val color: Color, val padding: PaddingValues)

@Composable
internal fun materialScrollStyle() = ScrollStyle(
    text = MaterialTheme.typography.titleMedium,
    color = MaterialTheme.colorScheme.onPrimary,
    padding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
)

/** A pill, which swells when held. */
@Composable
internal fun materialScrollTrack(spots: () -> ScrollSpots): Modifier {
    val scheme = MaterialTheme.colorScheme
    return Modifier.drawBehind {
        val at = spots()
        val middle = lerp(7.dp.toPx(), 12.dp.toPx(), at.held)
        val x = if (layoutDirection == LayoutDirection.Ltr) size.width - middle else middle

        fun bar(color: Color, width: Float, top: Float, foot: Float, alpha: Float = 1f) = drawRoundRect(
            color = color,
            topLeft = Offset(x - width / 2, top),
            size = Size(width, foot - top),
            cornerRadius = CornerRadius(minOf(width, foot - top) / 2),
            alpha = alpha,
        )
        if (at.share > 0f) bar(scheme.outlineVariant, 4.dp.toPx(), at.first, at.last, at.share)
        bar(scheme.primary, lerp(6.dp.toPx(), 14.dp.toPx(), at.held), at.top, at.top + at.height)
        val place = at.place ?: return@drawBehind
        val half = 2.dp.toPx()
        val rim = 2.dp.toPx()
        bar(scheme.surface, 20.dp.toPx() + rim * 2, place - half - rim, place + half + rim, at.share)
        bar(scheme.tertiary, 20.dp.toPx(), place - half, place + half, at.share)
    }
}

@Composable
internal fun materialScrollLabel(): Modifier =
    Modifier.background(MaterialTheme.colorScheme.primary, CircleShape)
