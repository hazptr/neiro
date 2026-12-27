package neiro.look.cut

import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import neiro.look.OpeningPart
import neiro.look.OpeningPlaces

/** The list is cut through the tapped cover, as slanted as a banner's foot, and its halves part; the page is behind them. */
internal object CutOpening : OpeningPart() {

    override val hasListTwice = true

    override fun DrawScope.page(p: Float, places: OpeningPlaces, drawContent: DrawScope.() -> Unit) {
        val cut = cut(places)
        val up = cut.up(p)
        val down = cut.down(p)
        clipPath(between(cut.left - up, cut.right - up, cut.right + down, cut.left + down)) { drawContent() }
    }

    override fun DrawScope.list(p: Float, places: OpeningPlaces, drawContent: DrawScope.() -> Unit) {
        val cut = cut(places)
        translate(top = -cut.up(p)) { clipPath(between(0f, 0f, cut.right, cut.left)) { drawContent() } }
        translate(top = cut.down(p)) {
            clipPath(between(cut.left, cut.right, size.height, size.height)) { drawContent() }
        }
    }

    /** Where the cut meets the sides of the screen. */
    private class Cut(val left: Float, val right: Float, private val height: Float, private val gutter: Float) {
        fun up(p: Float) = lerp(gutter, maxOf(left, right) + 1, p)
        fun down(p: Float) = lerp(gutter, height - minOf(left, right) + 1, p)
    }

    private fun DrawScope.cut(places: OpeningPlaces): Cut {
        val middle = places.from?.center
        val x = middle?.x ?: center.x
        val y = middle?.y ?: (size.height * WITHOUT_COVER)
        val rise = longCut(size.width.toDp()).toPx() * if (layoutDirection == LayoutDirection.Ltr) 1 else -1
        val left = y + rise * x / size.width
        return Cut(left, left - rise, size.height, 2.dp.toPx())
    }

    /** From side to side, between two slanted edges. */
    private fun DrawScope.between(topLeft: Float, topRight: Float, footRight: Float, footLeft: Float) = Path().apply {
        moveTo(0f, topLeft)
        lineTo(size.width, topRight)
        lineTo(size.width, footRight)
        lineTo(0f, footLeft)
        close()
    }

    private const val WITHOUT_COVER = 0.42f
}
