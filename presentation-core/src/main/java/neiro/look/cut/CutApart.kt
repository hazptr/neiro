package neiro.look.cut

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import neiro.look.LookMotion
import neiro.look.PickMark
import neiro.look.Reveal
import neiro.look.doneOf
import neiro.look.fromStart
import neiro.look.pickMark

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

/** Comes straight up from its foot, and stops. */
class CutRise(override val millis: Int) : Reveal {
    override fun ContentDrawScope.draw(spent: Float) = sunk(1 - doneOf(spent, millis))
}

/** Draws the content below its place, by [part] of its height, and nothing under its foot. */
internal fun ContentDrawScope.sunk(part: Float) {
    if (part <= 0f) return drawContent()
    val content = this
    // With its rim
    val over = Gutter.toPx()
    clipRect(-over, -over, size.width + over, size.height + over) {
        translate(top = (size.height + over * 2) * part) { content.drawContent() }
    }
}

/** The ground of a picked row: it leans into the margin only, or a tall row's text would run out of it. */
internal fun cutPickedRow(tone: Color): PickMark {
    val path = Path()
    return pickMark(CUT_PICK_MS, isCutBack = true) { seen, drawn ->
        val lean = leanPx(size.height).coerceAtMost(16.dp.toPx())
        path.rewind()
        path.panel(-lean, 0f, (size.width + lean) * drawn - lean, size.height, lean, start = false)
        fromStart { clipRect { drawPath(path, tone, alpha = seen) } }
    }
}

private const val CUT_PICK_MS = LookMotion.UNCOVER_MS
