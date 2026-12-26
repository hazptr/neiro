package neiro.look.line

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import neiro.look.fromStart
import neiro.look.rememberStill
import kotlin.math.abs
import kotlin.math.exp

/** The line at rest. */
val LineThin = 1.5.dp

/** The space at the sides of a screen. */
val LineMargin = 20.dp

const val LINE_MOVE_MS = 260

/** A swell's way along the line while something is worked on. */
internal const val LINE_WORK_MS = 900

/**
 * The line as a filled shape along the main axis from [from] to [to], its middle at [cross]; [half] is half its
 * thickness at a place, [bend] how far its middle is off there. All in px.
 */
inline fun Path.line(
    from: Float,
    to: Float,
    cross: Float,
    step: Float,
    vertical: Boolean = false,
    bend: (Float) -> Float = { 0f },
    half: (Float) -> Float,
) {
    if (to <= from) return
    val count = ((to - from) / step).toInt().coerceAtLeast(1)
    for (i in 0..count) {
        val at = from + (to - from) * i / count
        point(at, cross + bend(at) - half(at), vertical, first = i == 0)
    }
    for (i in count downTo 0) {
        val at = from + (to - from) * i / count
        point(at, cross + bend(at) + half(at), vertical)
    }
    close()
}

@PublishedApi
internal fun Path.point(main: Float, across: Float, vertical: Boolean, first: Boolean = false) {
    val x = if (vertical) across else main
    val y = if (vertical) main else across
    if (first) moveTo(x, y) else lineTo(x, y)
}

/** Half the thickness at [at] of a line [thin] thick (halved) with a swell of [peak] (halved) round [centre]. */
fun swell(at: Float, centre: Float, thin: Float, peak: Float, spread: Float): Float {
    val t = (at - centre) / spread
    return if (abs(t) > 4f) thin else thin + (peak - thin) * exp(-t * t)
}

/**
 * The line opening into a body from [left] to [right], [height] high, running out over [run]. [before], [after]: half
 * the line's thickness each side; null: a round end there instead. [overlap]: 2 dp. All in px.
 */
fun beadPath(
    left: Float,
    right: Float,
    cy: Float,
    height: Float,
    run: Float,
    before: Float?,
    after: Float?,
    overlap: Float,
) = Path().apply {
    val a = height / 2
    val k = minOf(a * 1.45f, (right - left) / 2)
    if (before != null) {
        moveTo(left - run, cy - before)
        shoulder(left - run, left - overlap, left + k * .12f, left + k, cy - before, cy - a)
    } else {
        moveTo(left + a, cy - a)
    }
    if (after != null) {
        lineTo(right - k, cy - a)
        shoulder(right - k, right - k * .12f, right + overlap, right + run, cy - a, cy - after)
        lineTo(right + run, cy + after)
        shoulder(right + run, right + overlap, right - k * .12f, right - k, cy + after, cy + a)
    } else {
        lineTo(right - a, cy - a)
        arcTo(Rect(right - height, cy - a, right, cy + a), -90f, 180f, false)
    }
    if (before != null) {
        lineTo(left + k, cy + a)
        shoulder(left + k, left + k * .12f, left - overlap, left - run, cy + a, cy + before)
    } else {
        lineTo(left + a, cy + a)
        arcTo(Rect(left, cy - a, left + height, cy + a), 90f, 180f, false)
    }
    close()
}

/**
 * From level at [y0] to level at [y1], along as a curve with the points [x0] to [x3] goes. It bends from nothing at both
 * ends: a plain curve starts as round as it goes on, which shows as an edge where the flat ends.
 */
private fun Path.shoulder(x0: Float, x1: Float, x2: Float, x3: Float, y0: Float, y1: Float) {
    fun x(t: Float) = (1 - t).let { it * it * it * x0 + 3 * it * it * t * x1 + 3 * it * t * t * x2 + t * t * t * x3 }
    fun dx(t: Float) = (1 - t).let { 3 * (it * it * (x1 - x0) + 2 * it * t * (x2 - x1) + t * t * (x3 - x2)) }
    fun y(t: Float) = y0 + (y1 - y0) * (t * t * t * (t * (t * 6 - 15) + 10))
    fun dy(t: Float) = (y1 - y0) * (30 * t * t * (1 - t) * (1 - t))
    val third = 1f / SHOULDER_PARTS / 3
    for (i in 0 until SHOULDER_PARTS) {
        val s = i.toFloat() / SHOULDER_PARTS
        val e = (i + 1f) / SHOULDER_PARTS
        cubicTo(x(s) + dx(s) * third, y(s) + dy(s) * third, x(e) - dx(e) * third, y(e) - dy(e) * third, x(e), y(e))
    }
}

private const val SHOULDER_PARTS = 4

/** This path with its axes swapped: a bead for the line standing up. */
fun Path.stood(): Path = apply {
    transform(
        Matrix().apply {
            values[Matrix.ScaleX] = 0f
            values[Matrix.SkewY] = 1f
            values[Matrix.SkewX] = 1f
            values[Matrix.ScaleY] = 0f
        },
    )
}

/** A plain piece of the line. */
fun DrawScope.restLine(from: Float, to: Float, cross: Float, color: Color, vertical: Boolean = false) {
    if (to <= from) return
    val thin = LineThin.toPx()
    drawRect(
        color = color,
        topLeft = if (vertical) Offset(cross - thin / 2, from) else Offset(from, cross - thin / 2),
        size = if (vertical) Size(thin, to - from) else Size(to - from, thin),
    )
}

/**
 * The way read, from the start edge: up to [share] thick, [peak] at its end, then the line at rest in [rule]. All read
 * is [peak] all the way.
 */
fun wayPath(width: Float, share: Float, cross: Float, thin: Float, peak: Float): Path? {
    if (share <= 0f) return null
    val end = (width * share.coerceAtMost(1f)).coerceAtLeast(peak * 1.5f)
    val whole = share >= 1f
    val stop = end - peak / 2
    // Few points and no hollows: a library draws dozens of these in every frame it scrolls
    val start = if (whole) peak / 2 else thin / 2
    val bend = if (whole) peak / 2 else thin / 2 + (peak - thin) / 2 * 0.72f
    return Path().apply {
        moveTo(0f, cross - start)
        quadraticTo(stop * 0.32f, cross - bend, stop, cross - peak / 2)
        arcTo(Rect(stop - peak / 2, cross - peak / 2, stop + peak / 2, cross + peak / 2), -90f, 180f, false)
        quadraticTo(stop * 0.32f, cross + bend, 0f, cross + start)
        close()
    }
}

/** Draws [wayPath] and what is left of the line up to [until]. */
fun DrawScope.way(share: Float, cross: Float, color: Color, rule: Color, peak: Dp, until: Float = size.width) {
    val top = peak.toPx()
    val path = wayPath(until, share, cross, LineThin.toPx(), top)
    val end = if (path == null) 0f else (until * share.coerceAtMost(1f)).coerceAtLeast(top * 1.5f)
    restLine(end, until, cross, rule)
    if (path != null) drawPath(path, color)
}

/** Work of unknown length: a swell going along the line, end to end. */
@Composable
fun TravellingLine(color: Color, rule: Color, modifier: Modifier = Modifier, still: Boolean = rememberStill()) {
    val place = if (still) {
        null
    } else {
        rememberInfiniteTransition(label = "work").animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(LINE_WORK_MS, easing = LinearEasing), RepeatMode.Restart),
            label = "work",
        )
    }
    Canvas(modifier) {
        fromStart {
            val cross = size.height / 2
            restLine(0f, size.width, cross, rule)
            travellingSwell(place?.value, cross, color)
        }
    }
}

/** The swell of [TravellingLine] at [part] of its way, null for in the middle. */
internal fun DrawScope.travellingSwell(part: Float?, cross: Float, color: Color) {
    val spread = 28.dp.toPx().coerceAtMost(size.width / 5)
    val reach = spread * 2.4f
    // Eased in and out, and out of the picture at both ends, so the restart isn't seen
    val t = part?.let { it * it * (3 - 2 * it) } ?: 0.5f
    val centre = -reach + (size.width + reach * 2) * t
    val thin = LineThin.toPx() / 2
    drawPath(
        Path().apply {
            line(
                (centre - reach).coerceAtLeast(0f),
                (centre + reach).coerceAtMost(size.width),
                cross,
                3.dp.toPx(),
            ) { swell(it, centre, thin, 3.dp.toPx(), spread) }
        },
        color,
    )
}
