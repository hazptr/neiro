package neiro.look

import android.graphics.Rect
import android.os.SystemClock
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp

/** A look's sign that something loads, one drawing for screens ([LoadingSign]) and plain views. Each place has its own. */
abstract class LoadingMark {

    /** Null: as wide as the place it is in. */
    abstract val width: Dp?
    abstract val height: Dp

    abstract fun colors(look: LookColors, scheme: ColorScheme): LoadingColors

    /** [time]: ms on the uptime clock, so that one goes on where another stopped; null with animations off. */
    abstract fun DrawScope.draw(time: Long?, fill: LoadingFill, colors: LoadingColors)
}

data class LoadingColors(val done: Color, val rest: Color)

/** How much is there, eased: a download tells it in steps. */
class LoadingFill {

    /** 0 to 1. */
    var share = 0f
        private set

    /** From 0, nothing known of how much is there, to 1. */
    var known = 0f
        private set

    private var last: Long? = null

    /** On to [time] with [progress] there, 0 for unknown; a null time goes straight to it. */
    fun step(progress: Float, time: Long?) {
        val since = last?.let { time?.minus(it) }
        last = time
        val by = if (since == null) 1f else 1 - exp(-since.coerceAtLeast(0) / EASE_MS)
        val target = progress.coerceIn(0f, 1f)
        share = if (target < share) target else lerp(share, target, by)
        known = lerp(known, if (target > 0f) 1f else 0f, by)
    }
}

private const val EASE_MS = 120f

/**
 * The look's sign that something loads, filling up once [progress] isn't 0. It only moves while [isSeen], which is asked
 * every frame.
 */
@Composable
fun LoadingSign(modifier: Modifier = Modifier, progress: () -> Float = { 0f }, isSeen: () -> Boolean = { true }) {
    val look = LocalLook.current
    val mark = remember(look) { look.loading() }
    val colors = mark.colors(lookColors, MaterialTheme.colorScheme)
    val fill = remember { LoadingFill() }
    val still = rememberStill()
    var time by remember { mutableLongStateOf(SystemClock.uptimeMillis()) }
    val view = LocalView.current
    val currentIsSeen by rememberUpdatedState(isSeen)
    LaunchedEffect(still, view) {
        val seen = Rect()
        while (!still) {
            val moves = withFrameMillis { now ->
                (currentIsSeen() && view.getGlobalVisibleRect(seen)).also { if (it) time = now }
            }
            if (!moves) delay(UNSEEN_MS)
        }
    }
    Spacer(
        modifier
            .then(mark.width?.let { Modifier.width(it) } ?: Modifier.fillMaxWidth())
            .height(mark.height)
            .semantics {
                val part = progress()
                progressBarRangeInfo =
                    if (part > 0f) ProgressBarRangeInfo(part, 0f..1f) else ProgressBarRangeInfo.Indeterminate
            }
            .drawBehind {
                val now = if (still) null else time
                fill.step(progress(), now)
                with(mark) { draw(now, fill, colors) }
            },
    )
}

private const val UNSEEN_MS = 100L

/** Material's ring, turning; it grows and shrinks until it is known how much is there. */
internal class LoadingRing : LoadingMark() {
    override val width = 40.dp
    override val height = 40.dp

    override fun colors(look: LookColors, scheme: ColorScheme) = LoadingColors(
        scheme.primary,
        scheme.secondaryContainer,
    )

    override fun DrawScope.draw(time: Long?, fill: LoadingFill, colors: LoadingColors) {
        val turn = time.partOf(TURN_MS) ?: 0f
        val stroke = Stroke(4.dp.toPx(), cap = StrokeCap.Round)
        val start = turn * 360f - 90f
        // Back at its size when the next turn begins
        val unknown = 155f - 125f * cos(turn * 2 * PI).toFloat()
        val sweep = lerp(unknown, fill.share * 360f, fill.known)
        // The caps are round, so the arcs stop a cap short of the gap on both sides
        val gap = Math.toDegrees(2.0 * stroke.width / ((size.width - stroke.width) / 2)).toFloat()
        arc(start + sweep + gap, 360f - sweep - 2 * gap, colors.rest.copy(colors.rest.alpha * fill.known), stroke)
        arc(start, sweep, colors.done, stroke)
    }

    private fun DrawScope.arc(start: Float, sweep: Float, color: Color, stroke: Stroke) {
        if (sweep <= 0f || color.alpha == 0f) return
        val inset = stroke.width / 2
        drawArc(
            color = color,
            startAngle = start,
            sweepAngle = sweep,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = Size(size.width - stroke.width, size.height - stroke.width),
            style = stroke,
        )
    }
}

private const val TURN_MS = 2000

/** How far this time is into its round of [ms], 0 to 1. */
internal fun Long?.partOf(ms: Int): Float? = this?.let { it % ms / ms.toFloat() }
