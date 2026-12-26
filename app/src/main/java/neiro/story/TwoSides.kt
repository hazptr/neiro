package neiro.story

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import neiro.look.appLook
import tachiyomi.presentation.core.components.TwoPanelBox

/** Over the series where its chapters are beside it, as wide as that side. */
@Composable
internal fun Modifier.besideChapters(): Modifier {
    val sides = WindowInsets.systemBars.asPaddingValues()
    return layout { measurable, constraints ->
        val width = seriesWidth(constraints.maxWidth, sides, layoutDirection)
        val bar = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
        layout(constraints.maxWidth, bar.height) { bar.placeRelative(0, 0) }
    }.consumeWindowInsets(WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.End))
}

/** Where a snackbar stands while the chapters are beside the series: at their foot, not over [StoryFoot]. */
@Composable
fun overChapters(story: Story): Modifier {
    if (story.state.isAnySelected) return Modifier
    val sides = WindowInsets.systemBars.asPaddingValues()
    // Clear of the line that curves into the bar
    val least = appLook.railRoom + 8.dp
    return Modifier.layout { measurable, constraints ->
        val start = seriesWidth(constraints.maxWidth, sides, layoutDirection)
        val room = constraints.maxWidth - start - sides.calculateEndPadding(layoutDirection).roundToPx()
        val most = minOf(room - least.roundToPx(), (480.dp + SNACKBAR_SIDE * 2).roundToPx())
        val bar = measurable.measure(constraints.copy(minWidth = 0, maxWidth = most))
        val down = story.view.footHeight - (sides.calculateBottomPadding() + 8.dp - SNACKBAR_SIDE).roundToPx()
        layout(constraints.maxWidth, bar.height) {
            bar.placeRelative(start + maxOf((room - bar.width) / 2, least.roundToPx()), down)
        }
    }
}

/** What [neiro.ui.SnackbarHost] leaves round a bar. */
private val SNACKBAR_SIDE = 12.dp

/** As [TwoPanelBox] has it: a change there goes here too. */
private fun Density.seriesWidth(page: Int, sides: PaddingValues, direction: LayoutDirection): Int {
    val start = sides.calculateStartPadding(direction).roundToPx()
    val rest = page - start - sides.calculateEndPadding(direction).roundToPx()
    return start + (rest / 2).coerceAtMost(450.dp.roundToPx())
}
