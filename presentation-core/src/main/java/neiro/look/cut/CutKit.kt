package neiro.look.cut

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import neiro.look.LoadingColors
import neiro.look.LoadingFill
import neiro.look.LoadingMark
import neiro.look.LookColors
import neiro.look.LookEasing
import neiro.look.LookMotion
import neiro.look.fromStart
import neiro.look.partOf
import kotlin.math.min

// What everything in Cut is drawn from: the panel, the gutter between two, the long cut, the split bar

/** The space between two panels. */
val Gutter = 4.dp

/** The page's side margin. */
val PageMargin = 16.dp

fun <T> cutSpec(millis: Int = LookMotion.CUT_MS): TweenSpec<T> = tween(millis, easing = LookEasing)

/** A panel's fill where nothing is picked; lets what it lies on through, so it shows on the page and on a sheet. */
val LookColors.tone: Color get() = ink.copy(alpha = 0.1f)

/** How far the side of a panel of [height] leans, its top edge to the right: 12 degrees, more when it is very low. */
fun leanOf(height: Dp): Dp = if (height < LOW) LOW_LEAN else height * LEAN

/** The space for neighbouring panels of [height] in a row, which overlap by their lean. */
fun gutterOf(height: Dp): Arrangement.HorizontalOrVertical =
    Arrangement.spacedBy(Gutter - leanOf(height))

fun Density.leanPx(height: Float): Float = if (height < LOW.toPx()) LOW_LEAN.toPx() else height * LEAN

/** A panel from [left] to [right], its [start] and [end] side leaning by [lean]. */
fun Path.panel(
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    lean: Float,
    start: Boolean = true,
    end: Boolean = true,
) {
    moveTo(if (start) left + lean else left, top)
    lineTo(right, top)
    lineTo(if (end) right - lean else right, bottom)
    lineTo(left, bottom)
    close()
}

/** A panel; [start], [end]: which sides lean. */
data class PanelShape(private val start: Boolean = true, private val end: Boolean = true) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val path = Path()
        path.panel(0f, 0f, size.width, size.height, min(density.leanPx(size.height), size.width / 2), start, end)
        return Outline.Generic(path.mirroredFor(layoutDirection, size.width))
    }
}

/** One of the two panels side by side that share a leaning gutter, straight at their outer ends; it reaches over its place there. */
data class SplitShape(private val isEnd: Boolean) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val lean = density.leanPx(size.height)
        val over = (lean - with(density) { Gutter.toPx() }) / 2
        val path = Path()
        if (isEnd) {
            path.panel(-over, 0f, size.width, size.height, lean, end = false)
        } else {
            path.panel(0f, 0f, size.width + over, size.height, lean, start = false)
        }
        return Outline.Generic(path.mirroredFor(layoutDirection, size.width))
    }
}

/** The long cut: a picture's lower edge, rising to the end by 6 degrees. */
data object LongCutShape : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val drop = with(density) { longCut(size.width.toDp()).toPx() }
        val path = Path().apply {
            lineTo(size.width, 0f)
            lineTo(size.width, size.height - drop)
            lineTo(0f, size.height)
            close()
        }
        return Outline.Generic(path.mirroredFor(layoutDirection, size.width))
    }
}

/** How much a picture's lower edge rises over [width]. */
fun longCut(width: Dp): Dp = (width * LONG_CUT).coerceAtMost(48.dp)

private fun Path.mirroredFor(direction: LayoutDirection, width: Float): Path = apply {
    if (direction != LayoutDirection.Rtl) return@apply
    transform(
        Matrix().apply {
            translate(width)
            scale(-1f, 1f)
        },
    )
}

/** Fills a panel behind the content; [color] is read when drawing. */
@Stable
fun Modifier.panel(
    start: Boolean = true,
    end: Boolean = true,
    maxLean: Dp = Dp.Infinity,
    color: () -> Color,
): Modifier = drawWithCache {
    val path = Path()
    val lean = min(leanPx(size.height), min(maxLean.toPx(), size.width / 2))
    path.panel(0f, 0f, size.width, size.height, lean, start, end)
    onDrawBehind { fromStart { drawPath(path, color()) } }
}

@Stable
fun Modifier.panel(color: Color, start: Boolean = true, end: Boolean = true): Modifier = panel(start, end) { color }

/**
 * The one that's picked in a strip: a leaning panel of ink with a gutter at its sides, [on] from 0 to 1. The strip
 * itself is one straight panel, so there is one slant in it and it says where you are. Nothing to lean against
 * [first] and [last], at the strip's ends.
 */
@Stable
fun Modifier.pickedPanel(on: State<Float>, colors: LookColors, first: Boolean, last: Boolean): Modifier =
    drawWithCache {
        val lean = leanPx(size.height)
        val gap = Gutter.toPx()
        val left = if (first) 0f else -gap
        val right = size.width + if (last) 0f else gap
        val rim = Path().apply { panel(left, 0f, right, size.height, lean, !first, !last) }
        val panel = Path().apply { panel(0f, 0f, size.width, size.height, lean, !first, !last) }
        onDrawBehind {
            if (on.value == 0f) return@onDrawBehind
            fromStart {
                drawPath(rim, colors.bg, alpha = on.value)
                drawPath(panel, colors.ink, alpha = on.value)
            }
        }
    }

/** An empty panel, only its frame. */
@Stable
fun Modifier.panelFrame(color: Color): Modifier = drawWithCache {
    val width = 2.dp.toPx()
    val inset = width / 2
    val lean = leanPx(size.height)
    val path = Path().apply { panel(inset, inset, size.width - inset, size.height - inset, lean) }
    onDrawBehind { fromStart { drawPath(path, color, style = Stroke(width)) } }
}

/** The split bar: [part] of it, read while drawing, in [done], a leaning gutter, the rest in [rest]. Straight at both ends. */
@Stable
fun Modifier.splitBar(part: () -> Float, done: Color, rest: Color): Modifier = drawWithCache {
    val (filled, left) = splitBar(size, part())
    onDrawBehind {
        fromStart {
            drawPath(filled, done)
            drawPath(left, rest)
        }
    }
}

/** The [splitBar] along the foot of a picture, [height] high on a gutter of [ground]. */
@Stable
fun Modifier.splitFoot(part: Float, height: Dp, done: Color, rest: Color, ground: Color): Modifier = drawWithCache {
    val bar = size.copy(height = height.toPx())
    val (filled, left) = splitBar(bar, part)
    val top = size.height - bar.height
    val gap = SplitGap.toPx()
    onDrawWithContent {
        drawContent()
        drawRect(ground, Offset(0f, top - gap), bar.copy(height = bar.height + gap))
        translate(top = top) {
            fromStart {
                drawPath(filled, done)
                drawPath(left, rest)
            }
        }
    }
}

/** The filled part of a split bar and the rest of it. */
private fun Density.splitBar(size: Size, part: Float): Pair<Path, Path> {
    val lean = leanPx(size.height)
    val gap = 2.dp.toPx()
    val filled = Path()
    val left = Path()
    when {
        part <= 0f -> left.panel(0f, 0f, size.width, size.height, lean, start = false, end = false)
        part >= 1f -> filled.panel(0f, 0f, size.width, size.height, lean, start = false, end = false)
        else -> {
            // Seen from the first chapter on, and still open before the last
            val end = (part * size.width).coerceIn(lean + gap, size.width - 2 * lean - gap)
            filled.panel(0f, 0f, end + lean / 2, size.height, lean, start = false)
            left.panel(end - lean / 2 + gap, 0f, size.width, size.height, lean, end = false)
        }
    }
    return filled to left
}

/** What [splitFoot] has over it. */
val SplitGap = 1.5.dp

/** Three panels, filled one after another up to [filled], from 0 to 3. */
@Composable
internal fun ThreePanels(filled: () -> Float, done: Color, rest: Color, modifier: Modifier) {
    Spacer(
        modifier.drawWithCache {
            val part = Path()
            onDrawBehind {
                fromStart {
                    threePanels(3f, rest, part)
                    threePanels(filled(), done, part)
                }
            }
        },
    )
}

/** The panels of [ThreePanels] up to [filled]; [path] is used for them. */
private fun DrawScope.threePanels(filled: Float, color: Color, path: Path) {
    val lean = leanPx(size.height)
    val gap = Gutter.toPx()
    // The width each takes in the row, without its lean
    val step = (size.width - lean + gap) / 3
    path.rewind()
    for (i in 0..2) {
        val share = (filled - i).coerceAtMost(1f)
        if (share <= 0f) break
        path.panel(i * step, 0f, i * step + (step - gap) * share + lean, size.height, lean)
    }
    drawPath(path, color)
}

/**
 * Three panels filled one after another, again and again; fainter once it is known how much is
 * there, which fills them over that.
 */
internal class CutLoadingMark : LoadingMark() {
    override val width = 56.dp
    override val height = 40.dp

    private val path = Path()

    override fun colors(look: LookColors, scheme: ColorScheme) = LoadingColors(look.ink, look.tone)

    override fun DrawScope.draw(time: Long?, fill: LoadingFill, colors: LoadingColors) = fromStart {
        threePanels(3f, colors.rest, path)
        val round = time.partOf(CUT_WORK_MS) ?: if (fill.known == 0f) 1f else 0f
        threePanels(round * 3, colors.done.copy(alpha = lerp(1f, 0.3f, fill.known)), path)
        threePanels(fill.share * 3, colors.done, path)
    }
}

private const val CUT_WORK_MS = 900

/** [ThreePanels] while something of unknown length goes on; all filled with animations off. */
@Composable
internal fun WorkingPanels(done: Color, rest: Color, modifier: Modifier) {
    val filled by rememberInfiniteTransition(label = "panels").animateFloat(
        initialValue = 0f,
        targetValue = 3f,
        animationSpec = infiniteRepeatable(tween(CUT_WORK_MS, easing = LinearEasing)),
        label = "panels",
    )
    ThreePanels({ filled }, done, rest, modifier)
}

/** An empty page: its frame, and one long cut through it. */
fun Modifier.emptyPage(color: Color): Modifier = drawWithCache {
    val line = 2.dp.toPx()
    val gap = Gutter.toPx()
    val height = size.height * 0.56f
    val drop = size.width * 0.22f
    val upper = Path().apply {
        moveTo(line, line)
        lineTo(size.width - line, line)
        lineTo(size.width - line, height - drop / 2 - gap / 2)
        lineTo(line, height + drop / 2 - gap / 2)
        close()
    }
    val lower = Path().apply {
        moveTo(line, height + drop / 2 + gap)
        lineTo(size.width - line, height - drop / 2 + gap)
        lineTo(size.width - line, size.height - line)
        lineTo(line, size.height - line)
        close()
    }
    onDrawBehind {
        fromStart {
            drawPath(upper, color, style = Stroke(line))
            drawPath(lower, color, style = Stroke(line))
        }
    }
}

/** Ink along an edge, [width] wide, inside. */
fun DrawScope.frame(color: Color, width: Float) = drawRect(
    color = color,
    topLeft = Offset(width / 2, width / 2),
    size = Size(size.width - width, size.height - width),
    style = Stroke(width),
)

private const val LEAN = 0.2126f
private const val LONG_CUT = 0.105f
private val LOW = 12.dp
private val LOW_LEAN = 4.dp
