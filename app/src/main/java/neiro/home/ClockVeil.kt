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
            drawRect(
                Brush.verticalGradient(
                    0f to stop(0.9f, 1f),
                    edge * 0.65f to stop(0.82f, 1f),
                    edge to stop(0.6f, 0.95f),
                    (edge + 1f) / 2 to stop(0.22f, 0.3f),
                    1f to stop(0f, 0f),
                ),
            )
        },
    )
}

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
