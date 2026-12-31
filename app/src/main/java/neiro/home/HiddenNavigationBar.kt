package neiro.home

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp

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
