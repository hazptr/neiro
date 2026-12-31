package neiro.look.line

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import neiro.look.FootRail
import neiro.look.footGround
import neiro.look.fromStart
import neiro.look.lookColors
import kotlin.math.round

/**
 * Goes on a bar at the foot of the series' side: the chapters' line beside it, at their [rail] and [railStart] from its
 * side, curves into the bar's, [cy] from its top. The rows know nothing of it: what they draw is covered from the curve on, and narrows to the thin
 * line over it. [isTurned]: the chapters are at the bar's start.
 */
@Composable
internal fun Modifier.curvesInto(rail: FootRail, railStart: Dp, isTurned: Boolean, cy: Density.() -> Float): Modifier {
    val colors = lookColors
    val density = LocalDensity.current
    var height by remember { mutableFloatStateOf(0f) }
    val isJoined by remember(rail, density) {
        derivedStateOf {
            val first = rail()?.start
            // Not known yet where the curve is: there nearly always is one
            first != null && (height == 0f || with(density) { first < cy() - (High + Neck).toPx() - height })
        }
    }
    val joined = animateFloatAsState(if (isJoined) 1f else 0f, tween(150), label = "curve")
    return footGround().onSizeChanged { height = it.height.toFloat() }.drawWithCache {
        val middle = cy()
        val thin = LineThin.toPx()
        // On whole pixels, so that no seam shows where its parts meet
        val turn = round(middle - High.toPx())
        val x = size.width + railStart.toPx()
        val end = round(x - Wide.toPx())
        val cover = Path().apply {
            narrowTo(x, turn, -Before.toPx(), size.height, this@drawWithCache)
            narrowTo(x, turn, After.toPx(), size.height, this@drawWithCache)
        }
        val curve = Path().apply {
            moveTo(x, turn)
            cubicTo(x, turn + High.toPx() * 0.6f, x - Wide.toPx() * 0.4f, middle, end, middle)
        }
        val blend = 16.dp.toPx()
        val blendIn = Brush.verticalGradient(listOf(colors.rule.copy(alpha = 0f), colors.rule), -blend, 0f)
        onDrawWithContent {
            fromStart(isTurned) { restLine(0f, size.width, middle, colors.rule) }
            drawContent()
            val part = joined.value
            if (part == 0f) return@onDrawWithContent
            fromStart(isTurned) {
                // What is left of the bar's own line past where the curve comes in
                drawRect(colors.bg, Offset(end, middle - thin), Size(size.width - end, thin * 2), part)
                drawPath(cover, colors.bg, part)
                val last = rail()?.let { (size.height + it.endInclusive).coerceAtMost(turn) } ?: turn
                translate(top = last) {
                    drawRect(blendIn, Offset(x - thin / 2, -blend), Size(thin, blend), part)
                }
                drawRect(colors.rule, Offset(x - thin / 2, last), Size(thin, turn - last), part)
                drawPath(curve, colors.rule, part, Stroke(thin))
            }
        }
    }
}

/** What lies over one [side] of the line at [x]: it closes in on the line until [turn], and from there covers it too. */
private fun Path.narrowTo(x: Float, turn: Float, side: Float, foot: Float, density: Density) = with(density) {
    val out = if (side < 0) -1 else 1
    val from = turn - Neck.toPx()
    val thin = LineThin.toPx() / 2
    val steps = 20
    moveTo(x + out * Before.toPx(), from)
    for (i in 0..steps) {
        val left = 1 - i / steps.toFloat()
        lineTo(x + out * (thin + (Before.toPx() - thin) * left * left), from + Neck.toPx() * i / steps)
    }
    lineTo(x, turn)
    lineTo(x, foot)
    lineTo(x + side, foot)
    lineTo(x + side, turn)
    lineTo(x + out * Before.toPx(), turn)
    close()
}

/** The curve, and how far over it the line starts to narrow. */
private val Wide = 46.dp
private val High = 72.dp
private val Neck = 40.dp

/** What is covered before and after the line: the chapters' numbers start right there. */
private val Before = 9.dp
private val After = 17.dp
