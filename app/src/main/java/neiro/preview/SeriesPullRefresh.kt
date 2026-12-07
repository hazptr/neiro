package neiro.preview

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.material3.pulltorefresh.pullToRefresh
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * The series page's (and Browse's) pull to refresh, in place of Mihon's `PullRefresh`: the same gesture and indicator, but the
 * indicator only follows the finger. Released past the threshold, it starts the refresh and goes away; the page's
 * progress line shows the refresh. No pull starts while a refresh runs. With [header] (phone) the indicator is drawn by
 * [SeriesHeaderOverlay], above the cover, at the place this one would have.
 */
@Composable
fun SeriesPullRefresh(
    refreshing: Boolean,
    enabled: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    indicatorPadding: PaddingValues = PaddingValues(0.dp),
    header: SeriesHeaderState? = null,
    content: @Composable () -> Unit,
) {
    val own = rememberPullToRefreshState()
    val state = header?.pull ?: own
    Box(
        modifier = modifier.pullToRefresh(
            isRefreshing = false,
            state = state,
            enabled = enabled && !refreshing,
            onRefresh = onRefresh,
        ),
    ) {
        content()
        if (header == null) {
            PullIndicator(state, Modifier.align(Alignment.TopCenter).padding(indicatorPadding))
        } else {
            Box(
                Modifier
                    .matchParentSize()
                    .padding(indicatorPadding)
                    .onGloballyPositioned { header.pullArea = it.boundsInRoot() },
            )
        }
    }
}

/** The phone's pull indicator, drawn from the top bar's slot so it shows above the cover. */
@Composable
internal fun SeriesPullIndicator(state: SeriesHeaderState) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    Box(
        Modifier
            .onGloballyPositioned { origin = it.positionInRoot() }
            .layout { measurable, _ ->
                val width = state.pullArea.width.roundToInt().coerceAtLeast(0)
                val placeable = measurable.measure(Constraints.fixedWidth(width))
                // No size of its own, so the top bar's height and touch area stay Mihon's
                layout(0, 0) { placeable.place(0, 0) }
            }
            .graphicsLayer {
                val area = state.pullArea
                if (area == Rect.Zero) {
                    alpha = 0f
                    return@graphicsLayer
                }
                translationX = area.left - origin.x
                translationY = area.top - origin.y
            },
        contentAlignment = Alignment.TopCenter,
    ) {
        PullIndicator(state.pull, Modifier)
    }
}

@Composable
private fun PullIndicator(state: PullToRefreshState, modifier: Modifier) {
    PullToRefreshDefaults.Indicator(
        modifier = modifier,
        isRefreshing = false,
        state = state,
        containerColor = MaterialTheme.colorScheme.surfaceVariant,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
