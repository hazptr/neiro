package neiro.look.cut

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import neiro.look.fromStart
import neiro.look.lookColors

// The actions for what is picked, as panels that a leaning edge uncovers from the start

/** [count] panels side by side, straight only at the row's own ends. */
@Composable
internal fun cutActionPanels(count: Int): Modifier {
    val tone = lookColors.tone
    return Modifier.drawWithCache {
        val lean = leanPx(size.height)
        val gap = Gutter.toPx()
        // The width each takes in the row, without its lean
        val step = (size.width - lean + gap) / count
        val panels = Path()
        for (index in 0 until count) {
            val left = index * step
            panels.panel(left, 0f, left + step - gap + lean, size.height, lean, index > 0, index < count - 1)
        }
        onDrawBehind { fromStart { drawPath(panels, tone) } }
    }
}

/** Uncovered from the start up to a leaning edge, [part] of the way. */
internal fun Modifier.cutTo(part: () -> Float): Modifier = cutAt(ClipOp.Intersect, part)

/** Covered from the start up to there. */
internal fun Modifier.cutFrom(part: () -> Float): Modifier = cutAt(ClipOp.Difference, part)

private fun Modifier.cutAt(side: ClipOp, part: () -> Float): Modifier = drawWithCache {
    val lean = leanPx(size.height)
    val path = Path()
    onDrawWithContent {
        val at = part()
        val isWhole = at == if (side == ClipOp.Intersect) 1f else 0f
        if (isWhole) return@onDrawWithContent drawContent()
        val edge = CutEdges.of(size.width, lean, from = 0f, at).end
        path.rewind()
        path.panel(-lean, 0f, edge + lean / 2, size.height, lean, start = false)
        fromStart { clipPath(path, side) { fromStart { this@onDrawWithContent.drawContent() } } }
    }
}
