package neiro.preview

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp

/** Dims a header fact while a refresh runs over details already shown. */
internal fun Modifier.dimWhileRefreshing(fill: SeriesFill): Modifier = graphicsLayer {
    compositingStrategy = CompositingStrategy.ModulateAlpha
    alpha = 1f - (1f - SeriesFill.REFRESH_DIM) * fill.refreshStrength.value
}

/**
 * The refresh's progress line: primary on a clear track. With animations off in the system the indeterminate one
 * never draws, so it is a still, full line then.
 */
@Composable
private fun RefreshIndicator(fill: SeriesFill, modifier: Modifier) {
    if (fill.reducedMotion) {
        LinearProgressIndicator(
            progress = { 1f },
            modifier = modifier.height(LINE_HEIGHT),
            color = MaterialTheme.colorScheme.primary,
            trackColor = Color.Transparent,
            drawStopIndicator = {},
        )
    } else {
        LinearProgressIndicator(
            modifier = modifier.height(LINE_HEIGHT),
            color = MaterialTheme.colorScheme.primary,
            trackColor = Color.Transparent,
        )
    }
}

/**
 * The phone's refresh line, drawn from the top bar's slot across the window: along the hero's bottom edge, and once
 * that edge scrolls under the top bar, along the bar's bottom edge, so it stays in view however far the list scrolled.
 */
@Composable
internal fun SeriesRefreshLine(state: SeriesHeaderState) {
    val fill = state.fill
    if (!fill.refreshShown) return
    val width = LocalWindowInfo.current.containerSize.width
    var origin by remember { mutableStateOf(Offset.Zero) }
    RefreshIndicator(
        fill,
        Modifier
            .onGloballyPositioned { origin = it.positionInRoot() }
            .layout { measurable, _ ->
                val placeable = measurable.measure(Constraints.fixed(width, LINE_HEIGHT.roundToPx()))
                // No size of its own, so the top bar's height stays Mihon's
                layout(0, 0) { placeable.place(0, 0) }
            }
            .graphicsLayer {
                val heroBottom = state.heroBottom
                if (heroBottom <= 0f) {
                    alpha = 0f
                    return@graphicsLayer
                }
                val scrolled = state.scrolled()
                val hero = if (scrolled == Float.MAX_VALUE) state.barBottom else heroBottom - scrolled
                translationX = -origin.x
                translationY = maxOf(hero, state.barBottom) - size.height - origin.y
                alpha = fill.refreshStrength.value
            },
    )
}

/**
 * The tablet pane's content with its refresh line over it: along the hero's bottom edge ([heroBottom], in the pane's
 * pixels), or under the top bar ([barPx] below the pane's visible top) once the hero scrolls under it.
 */
@Composable
internal fun PaneWithRefreshLine(
    fill: SeriesFill,
    heroBottom: () -> Float,
    barPx: Float,
    content: @Composable BoxScope.() -> Unit,
) {
    // The pane's visible top in its own pixels: how far it has scrolled
    var visibleTop by remember { mutableFloatStateOf(0f) }
    Box(
        Modifier.onGloballyPositioned { visibleTop = it.boundsInRoot().top - it.positionInRoot().y },
    ) {
        content()
        if (fill.refreshShown) {
            RefreshIndicator(
                fill,
                Modifier
                    .align(Alignment.TopStart)
                    .fillMaxWidth()
                    .graphicsLayer {
                        val bottom = heroBottom()
                        if (bottom <= 0f) {
                            alpha = 0f
                            return@graphicsLayer
                        }
                        translationY = maxOf(bottom, visibleTop + barPx) - size.height
                        alpha = fill.refreshStrength.value
                    },
            )
        }
    }
}

private val LINE_HEIGHT = 3.dp
