package neiro.home

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.util.lerp

/**
 * Keeps the clock readable over a page that starts with a picture, [scrolled] pixels far: the page's [background] over the picture, fading out below
 * the status bar, and closed there once the picture's lower edge has scrolled up to it. [top] is the status bar's
 * height; [pictureHeight] is in pixels, 0 without a picture.
 */
@Composable
internal fun ClockVeil(top: Dp, background: Color, scrolled: () -> Float, pictureHeight: Density.() -> Float) {
    val tail = min(top, 32.dp)
    Spacer(
        Modifier.fillMaxWidth().height(top + tail).drawBehind {
            val bar = top.toPx()
            if (bar == 0f) return@drawBehind
            val closed = ((scrolled() - pictureHeight()) / bar + 2f).coerceIn(0f, 1f)
            val edge = bar / size.height
            fun stop(open: Float, shut: Float) = background.copy(alpha = lerp(open, shut, closed))
            drawVeil(edge, stop(0.9f, 1f), stop(0.82f, 1f), stop(0.6f, 0.95f), stop(0.22f, 0.3f))
        },
    )
}

/** The same over a page that needs none at its top: as much of it as [strength] says, in the [color] of what is there. */
@Composable
internal fun ClockVeil(top: Dp, modifier: Modifier, color: () -> Color, strength: () -> Float) {
    Spacer(
        modifier.height(top + min(top, 32.dp)).drawBehind {
            val shown = strength()
            if (top == 0.dp || shown == 0f) return@drawBehind
            fun stop(alpha: Float) = color().let { it.copy(alpha = alpha * shown) }
            drawVeil(top.toPx() / size.height, stop(1f), stop(1f), stop(0.95f), stop(0.3f))
        },
    )
}

/** Down to nothing; [edge] is where the status bar ends. */
private fun DrawScope.drawVeil(edge: Float, top: Color, low: Color, foot: Color, tail: Color) = drawRect(
    Brush.verticalGradient(
        0f to top,
        edge * 0.65f to low,
        edge to foot,
        (edge + 1f) / 2 to tail,
        1f to tail.copy(alpha = 0f),
    ),
)

/**
 * The navigation bar's height while it's hidden: it comes back a moment after the reader closes. Home keeps its room,
 * so the picture is at once where it stays.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun hiddenNavigationBar(): Dp {
    val density = LocalDensity.current
    val hidden = WindowInsets.navigationBarsIgnoringVisibility.getBottom(density) -
        WindowInsets.navigationBars.getBottom(density)
    return with(density) { hidden.coerceAtLeast(0).toDp() }
}
