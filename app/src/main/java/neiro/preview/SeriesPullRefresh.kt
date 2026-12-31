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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import neiro.look.PictureColors
import neiro.story.SeriesOpening

/**
 * The series page's (and Browse's) pull to refresh, in place of Mihon's `PullRefresh`: the same gesture and indicator, but the
 * indicator only follows the finger. Released past the threshold, it starts the refresh and goes away; the page's
 * progress line shows the refresh. No pull starts while a refresh runs. [behind]: how much of the content's top is
 * under the clock.
 */
@Composable
fun SeriesPullRefresh(
    refreshing: Boolean,
    enabled: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    indicatorPadding: PaddingValues = PaddingValues(0.dp),
    behind: Dp = 0.dp,
    content: @Composable () -> Unit,
) {
    val state = rememberPullToRefreshState()
    Box(
        modifier = modifier.pullToRefresh(
            isRefreshing = false,
            state = state,
            enabled = enabled && !refreshing,
            onRefresh = onRefresh,
        ),
    ) {
        content()
        // It comes over the clock, whose signs stay as they are
        PictureColors(SeriesOpening.isClockOnBanner) {
            PullIndicator(state, behind, Modifier.align(Alignment.TopCenter).padding(indicatorPadding))
        }
    }
}

@Composable
private fun PullIndicator(state: PullToRefreshState, behind: Dp, modifier: Modifier) {
    if (neiro.look.lookPull(state, refreshing = false, modifier, behind)) return
    PullToRefreshDefaults.Indicator(
        modifier = modifier,
        isRefreshing = false,
        state = state,
        containerColor = MaterialTheme.colorScheme.surfaceVariant,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
