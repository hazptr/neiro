package neiro.setup

import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import neiro.look.appLook
import neiro.look.lookColors
import kotlin.math.cos
import kotlin.math.sin

/**
 * The page on the first screen, in place of a drawn one: empty panels in the look's shapes and colours. A picture for
 * it replaces this file; it has to hold up cut to any height and on white as on black. Only [done] of it is inked, panel
 * by panel in reading order; the rest is outlines.
 */
@Composable
internal fun SetupPage(modifier: Modifier, done: Float = 1f) {
    val inked by rememberUpdatedState(done)
    val colors = lookColors
    val panels = MaterialTheme.shapes.medium
    val bubbles = MaterialTheme.shapes.extraLarge
    val gutter = appLook.gap
    // On black as little would hardly be seen
    val isBlack = colors.bg == Color.Black
    val tone = lerp(colors.bg, colors.ink, if (isBlack) 0.22f else 0.1f)
    val dark = lerp(colors.bg, colors.ink, if (isBlack) 0.34f else 0.24f)
    Spacer(
        modifier.drawWithCache {
            val gap = gutter.toPx()
            val width = size.width
            val height = size.height
            val split = width * 0.36f
            val first = height * 0.46f
            val second = height * 0.76f
            val sky = Rect(0f, 0f, width, first)
            val night = Rect(0f, first + gap, split, second)
            val rush = Rect(split + gap, first + gap, width, second)
            val city = Rect(0f, second + gap, width * 0.6f, height)
            val quiet = Rect(width * 0.6f + gap, second + gap, width, height)
            val order = listOf(sky, night, rush, city, quiet)
            val paths = order.associateWith { it.shaped(panels, this) }
            val outline = Stroke(1.5.dp.toPx())
            // Whole inside its panel, or its neighbours and the screen's edge would cut it
            val outlines = order.associateWith { it.deflate(outline.width / 2).shaped(panels, this) }
            val said = Rect(
                Offset(night.left + night.width * 0.18f, night.top + night.height * 0.16f),
                Size(night.width * 0.64f, night.height * 0.34f),
            ).shaped(bubbles, this)
            onDrawBehind {
                fun panel(at: Rect, ground: Color, content: DrawScope.() -> Unit) {
                    val share = (inked * order.size - order.indexOf(at)).coerceIn(0f, 1f)
                    if (share < 1f) drawPath(outlines.getValue(at), colors.rule, style = outline)
                    if (share == 0f) return
                    clipRect(at.left, at.top, at.left + at.width * share, at.bottom) {
                        clipPath(paths.getValue(at)) {
                            drawRect(ground, at.topLeft, at.size)
                            content()
                        }
                    }
                }
                panel(sky, tone) {
                    drawCircle(colors.bg, sky.height * 0.24f, Offset(sky.width * 0.7f, sky.height * 0.5f))
                    hill(sky, from = 0.7f, to = 0.92f, dark)
                    hill(sky, from = 0.98f, to = 0.76f, colors.ink)
                }
                panel(night, colors.ink) { drawPath(said, colors.bg) }
                panel(rush, tone) { rays(rush, colors.accent) }
                panel(city, dark) {
                    val step = city.width / HOUSES.size
                    HOUSES.forEachIndexed { index, share ->
                        val top = city.bottom - city.height * share
                        // A pixel over the next, or a seam shows between them
                        drawRect(colors.ink, Offset(city.left + step * index, top), Size(step + 1, city.height * share))
                    }
                }
                panel(quiet, tone) {
                    drawCircle(colors.accent, quiet.width * 0.16f, quiet.center)
                }
            }
        },
    )
}

private val HOUSES = listOf(0.3f, 0.62f, 0.44f, 0.8f, 0.36f, 0.56f)

private fun Rect.shaped(shape: Shape, density: Density): Path = Path().also {
    it.addOutline(shape.createOutline(size, LayoutDirection.Ltr, density))
    it.translate(topLeft)
}

/** Ground across [at], its edge going from one share of the height to another. */
private fun DrawScope.hill(at: Rect, from: Float, to: Float, color: Color) {
    val path = Path().apply {
        moveTo(at.left, at.top + at.height * from)
        quadraticTo(at.center.x, at.top + at.height * (minOf(from, to) - 0.08f), at.right, at.top + at.height * to)
        lineTo(at.right, at.bottom)
        lineTo(at.left, at.bottom)
        close()
    }
    drawPath(path, color)
}

/** Lines of speed out of the lower corner of [at]. */
private fun DrawScope.rays(at: Rect, color: Color) {
    val reach = at.width + at.height
    val from = Offset(at.left + at.width * 0.12f, at.bottom - at.height * 0.12f)
    fun end(degrees: Float) = Math.toRadians(degrees.toDouble()).let {
        from + Offset(cos(it).toFloat(), -sin(it).toFloat()) * reach
    }
    for (degrees in -60..200 step 20) {
        val path = Path().apply {
            moveTo(from.x, from.y)
            val near = end(degrees.toFloat())
            val far = end(degrees + 7f)
            lineTo(near.x, near.y)
            lineTo(far.x, far.y)
            close()
        }
        drawPath(path, color)
    }
}
