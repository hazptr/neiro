package neiro.look

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/** Brings them back when one of [listed] changes, not when the page itself comes back. */
@Composable
internal fun BarScroll.ShowOn(vararg listed: Any?) {
    val now = listed.contentHashCode()
    var before by rememberSaveable { mutableIntStateOf(now) }
    LaunchedEffect(this, now) {
        if (before == now) return@LaunchedEffect
        before = now
        show()
    }
}

/** [content], a page's top bar, as the header that goes with its list. */
fun BarScroll.header(
    content: @Composable (TopAppBarScrollBehavior) -> Unit,
): @Composable (TopAppBarScrollBehavior) -> Unit = { behavior ->
    Box(Modifier.goesUp(this, clockHeight())) { content(behavior) }
}

/**
 * Moves what this is on up as far as the header of [bars] is gone: behind the clock's strip, [clock] high, under which
 * the list then fades out. The room it takes stays the same, so nothing jumps.
 */
@Composable
internal fun Modifier.goesUp(bars: BarScroll?, clock: Dp): Modifier {
    if (bars == null) return this
    val ground = lookColors.bg
    val top = with(LocalDensity.current) { clock.roundToPx() }
    return onSizeChanged { bars.height = it.height - top }
        .drawWithContent {
            if (bars.headerGone().roundToInt() == 0) return@drawWithContent drawContent()
            val foot = top + FADE.toPx()
            val fade = Brush.verticalGradient(top / foot to ground, 1f to Color.Transparent, endY = foot)
            drawRect(fade, size = Size(size.width, foot))
            clipRect(top = top.toFloat()) { this@drawWithContent.drawContent() }
        }
        .layout { measurable, constraints ->
            val header = measurable.measure(constraints)
            layout(header.width, header.height) { header.place(0, -bars.headerGone().roundToInt()) }
        }
}

/** How far under the clock a list fades out. */
private val FADE = 16.dp
