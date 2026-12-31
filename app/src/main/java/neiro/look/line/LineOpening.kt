package neiro.look.line

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import neiro.look.LookColors
import neiro.look.OpeningPart
import neiro.look.OpeningPlaces
import neiro.story.SeriesOpening
import kotlin.math.PI
import kotlin.math.sin

/**
 * The line runs out from behind the tapped cover and rises with it to the banner's foot, and the page opens under it. The
 * banner comes up standing on it; the mark in the bar at the foot becomes the page's button.
 */
internal data class LineOpening(private val colors: LookColors) : OpeningPart() {

    override val hasPageTwice = true

    override fun DrawScope.list(p: Float, places: OpeningPlaces, drawContent: DrawScope.() -> Unit) = drawContent()

    override fun DrawScope.page(p: Float, places: OpeningPlaces, drawContent: DrawScope.() -> Unit) {
        val from = places.from
        val foot = places.bannerFoot
        val isJoined = !places.hasColumns && LineJoint.mark() != null
        val low = if (isJoined) size.height - LineJoint.footHeight(this) else size.height
        val start = from?.let { it.top + it.height * BEHIND_COVER } ?: low
        val line = lerp(start, if (places.hasBanner) foot else -8.dp.toPx(), p)
        val under = if (from == null) low else lerp(start, low, p)
        val arch = sin(PI.toFloat() * p)

        clipRect(top = line.coerceAtLeast(0f), bottom = under) {
            drawRect(colors.bg)
            drawContent()
        }
        val centre = lerp((from ?: places.cover).center.x, places.cover.center.x, p)
        if (from != null && p > 0f && p < 1f) lowerEdge(under, centre, BEND.toPx() * arch, (p * 8).coerceAtMost(1f))
        if (places.hasBanner) {
            clipRect(top = line - foot * p, bottom = line) {
                translate(top = line - foot) {
                    drawRect(colors.bg)
                    // Its place while its picture loads
                    drawRect(places.color, size = Size(size.width, foot), alpha = 0.3f)
                    drawContent()
                }
            }
        }
        // Until the page has its own there, the bar stays
        if (isJoined && LineJoint.hasFoot) {
            clipRect(top = low) {
                // The tabs are under it
                faded((p / 0.35f).coerceAtMost(1f)) {
                    drawRect(colors.bg)
                    drawContent()
                }
            }
        }
        val out = if (from == null) 1f else (p * 3.5f).coerceAtMost(1f)
        headerLine(places.color, colors.rule, centre, line, (7 + 6 * arch).dp.toPx(), out)
    }

    /** Where the page ends over the list, bent under the cover. */
    private fun DrawScope.lowerEdge(y: Float, centre: Float, bend: Float, alpha: Float) {
        val spread = 110.dp.toPx()
        val edge = Path().apply {
            moveTo(0f, y)
            var x = 0f
            while (x < size.width) {
                x = (x + 8.dp.toPx()).coerceAtMost(size.width)
                lineTo(x, y + swell(x, centre, 0f, bend, spread))
            }
        }
        val ground = Path().apply {
            addPath(edge)
            close()
        }
        drawPath(ground, colors.bg)
        drawPath(edge, colors.rule, alpha, Stroke(LineThin.toPx()))
    }

    private companion object {
        /** How far down the cover the line is while it hides it, as on the page. */
        const val BEHIND_COVER = 76 / 198f
        val BEND = 22.dp
    }
}

/** The bar at the screen's foot and the one of the page that takes its place, which share a line. */
internal object LineJoint {
    private var bar: LayoutCoordinates? = null
    private var inBar: (() -> ClosedFloatingPointRange<Float>)? = null
    private var foot: LayoutCoordinates? = null
    private var lastHeight = 0

    /** Goes on the bar whose [mark] goes on as the page's button: from where to where it is, from the bar's start. */
    fun Modifier.isBar(mark: () -> ClosedFloatingPointRange<Float>): Modifier = onPlaced {
        bar = it
        inBar = mark
    }

    /** Goes on the page's bar at the foot of the screen. */
    fun Modifier.isFoot(): Modifier = onPlaced { foot = it }

    /** The mark's sides from the start of the screen; null where there is no such bar on it. */
    fun mark(): ClosedFloatingPointRange<Float>? {
        val bar = bar?.takeIf { it.isAttached } ?: return null
        val screen = bar.findRootCoordinates().size
        val at = bar.positionInRoot()
        if (at.y >= screen.height) return null
        val mark = inBar?.invoke() ?: return null
        // As far from either side in both directions
        val start = minOf(at.x, screen.width - at.x - bar.size.width)
        return start + mark.start..start + mark.endInclusive
    }

    /** Whether the page has its bar already. */
    val hasFoot: Boolean
        get() = foot?.isAttached == true

    /** The page's, or what it will be. */
    fun footHeight(density: DrawScope): Float {
        foot?.takeIf { it.isAttached }?.let { lastHeight = it.size.height }
        return if (lastHeight > 0) lastHeight.toFloat() else with(density) { 96.dp.toPx() }
    }

    /** How far the mark is on its way to the button, null while it isn't. */
    fun share(): Float? {
        val move = SeriesOpening.move ?: return null
        val isJoined = move.isMoving && !move.isBeside && !SeriesOpening.setting.hasColumns && mark() != null
        return if (isJoined) SeriesOpening.p else null
    }
}

/**
 * What is new in the bar at the foot: it comes in while the mark becomes the button, and goes while that becomes the mark.
 * Drawn so, not a layer's alpha: that one doesn't change in the picture a page leaves from.
 */
internal fun Modifier.comesWithButton(): Modifier = drawWithContent {
    faded(LineJoint.share()?.let { ((it - 0.35f) / 0.4f).coerceIn(0f, 1f) } ?: 1f) { drawContent() }
}

private inline fun DrawScope.faded(alpha: Float, draw: () -> Unit) = when (alpha) {
    0f -> Unit

    1f -> draw()

    else -> drawIntoCanvas { canvas ->
        canvas.saveLayer(size.toRect(), Paint().also { it.alpha = alpha })
        draw()
        canvas.restore()
    }
}
