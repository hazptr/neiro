package neiro.look.cut

import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import neiro.look.Reveal
import neiro.look.doneOf

/** Uncovers what opens between two leaning edges that part [from] 0, its left, to 1: at a side only one moves. */
class CutApart(override val millis: Int, private val from: () -> Float) : Reveal {
    private val path = Path()

    override fun ContentDrawScope.draw(spent: Float) {
        if (spent >= millis) return drawContent()
        val content = this
        val lean = leanPx(size.height)
        val isRtl = layoutDirection == LayoutDirection.Rtl
        val edges = CutEdges.of(size.width, lean, if (isRtl) 1 - from() else from(), doneOf(spent, millis))
        // Past its top and foot, for the shadow
        val over = SHADOW.toPx()
        val by = lean / 2 + lean * over / size.height.coerceAtLeast(1f)
        fun x(at: Float) = if (isRtl) size.width - at else at
        path.rewind()
        path.moveTo(x(edges.start + by), -over)
        path.lineTo(x(edges.end + by), -over)
        path.lineTo(x(edges.end - by), size.height + over)
        path.lineTo(x(edges.start - by), size.height + over)
        path.close()
        clipPath(path) { content.drawContent() }
    }

    private companion object {
        val SHADOW = 24.dp
    }
}

/** Where the two edges of a cut are, halfway down it. */
data class CutEdges(val start: Float, val end: Float) {
    companion object {
        /** In [width], [part] open from [from]. Leaning by [lean], they are past its corners in the end. */
        fun of(width: Float, lean: Float, from: Float, part: Float): CutEdges {
            val first = -lean / 2
            val last = width + lean / 2
            val at = lerp(first, last, from)
            return CutEdges(lerp(at, first, part), lerp(at, last, part))
        }
    }
}
