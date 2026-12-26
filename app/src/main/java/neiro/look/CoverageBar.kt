package neiro.look

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/**
 * [runs] of the whole width, 0 to 1, as high as this in [has], over a line [rest] high in [lacks]. A gap stays in sight
 * however small it is, and so does a single chapter among many.
 */
internal fun Modifier.coverageBar(
    runs: List<ClosedFloatingPointRange<Float>>,
    has: Color,
    lacks: Color,
    rest: Dp,
): Modifier = drawWithCache {
    val least = 1.5.dp.toPx()
    val isLtr = layoutDirection == LayoutDirection.Ltr
    val path = Path()
    var drawn = 0f
    runs.forEach { run ->
        val from = (run.start * size.width).coerceAtLeast(if (drawn > 0f) drawn + least else 0f)
        val to = (run.endInclusive * size.width).coerceAtLeast(from + least).coerceAtMost(size.width)
        if (to <= from) return@forEach
        path.addRect(
            Rect(
                left = if (isLtr) from else size.width - to,
                top = 0f,
                right = if (isLtr) to else size.width - from,
                bottom = size.height,
            ),
        )
        drawn = to
    }
    val high = rest.toPx().coerceAtMost(size.height)
    onDrawBehind {
        drawRect(lacks, Offset(0f, (size.height - high) / 2), Size(size.width, high))
        drawPath(path, has)
    }
}
