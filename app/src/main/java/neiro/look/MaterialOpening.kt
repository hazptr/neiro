package neiro.look

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp

/** Material's container transform: the cover's cell grows into the page, which comes along with the cover. */
internal data class MaterialOpening(private val ground: Color) : OpeningPart() {

    override val isPartly: Boolean = true

    override fun DrawScope.page(p: Float, places: OpeningPlaces, drawContent: DrawScope.() -> Unit) {
        val from = places.from ?: return
        val corner = lerp(8.dp.toPx(), 28.dp.toPx(), (p * 3).coerceAtMost(1f)) * ((1 - p) * 8).coerceAtMost(1f)
        val cell = lerp(from, Rect(0f, 0f, size.width, size.height), p)
        clipPath(Path().apply { addRoundRect(RoundRect(cell, CornerRadius(corner))) }) {
            drawRect(ground)
            val way = (from.topLeft - places.cover.topLeft) * (1 - p)
            translate(way.x, way.y) { drawContent() }
        }
    }

    override fun DrawScope.list(p: Float, places: OpeningPlaces, drawContent: DrawScope.() -> Unit) {
        drawContent()
        drawRect(Color.Black, alpha = 0.32f * p)
    }
}
