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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import neiro.look.appLook
import neiro.look.windowWidth
import tachiyomi.presentation.core.components.TwoPanelBox

/** What the page keeps clear of, as its Scaffold does: [TwoPanelBox] divides what is left, a cutout at the side taken off. */
@Composable
internal fun pageInsets(): WindowInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)

/** Over the series where its chapters are beside it, as wide as that side; [isAtEnd] after them. */
@Composable
internal fun Modifier.besideChapters(isAtEnd: Boolean): Modifier {
    val insets = pageInsets()
    val sides = insets.asPaddingValues()
    val inside = if (isAtEnd) WindowInsetsSides.Start else WindowInsetsSides.End
    return layout { measurable, constraints ->
        val outer = if (isAtEnd) sides.end(layoutDirection) else sides.start(layoutDirection)
        val width = outer.roundToPx() + seriesWidth(constraints.maxWidth, sides, layoutDirection)
        val bar = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
        val page = constraints.maxWidth
        layout(page, bar.height) { bar.placeRelative(if (isAtEnd) page - width else 0, 0) }
    }.consumeWindowInsets(insets.only(inside))
}

/** Where the series' side starts on the page while it is [isAtEnd]. */
@Composable
internal fun seriesStart(isAtEnd: Boolean): Dp {
    if (!isAtEnd) return 0.dp
    val sides = pageInsets().asPaddingValues()
    val direction = LocalLayoutDirection.current
    val width = windowWidth()
    return with(LocalDensity.current) {
        width - sides.end(direction) - seriesWidth(width.roundToPx(), sides, direction).toDp()
    }
}

/** Where a snackbar stands while the chapters are beside the series: at their foot, not over [StoryFoot]. */
@Composable
fun overChapters(story: Story): Modifier {
    if (story.state.isAnySelected) return Modifier
    val sides = pageInsets().asPaddingValues()
    // Clear of the line that curves into the bar
    val least = appLook.railRoom + 8.dp
    return Modifier.layout { measurable, constraints ->
        val page = constraints.maxWidth
        val start = sides.start(layoutDirection).roundToPx()
        val series = seriesWidth(page, sides, layoutDirection)
        val room = page - start - sides.end(layoutDirection).roundToPx() - series
        val most = minOf(room - least.roundToPx(), (480.dp + SNACKBAR_SIDE * 2).roundToPx())
        val bar = measurable.measure(constraints.copy(minWidth = 0, maxWidth = most))
        val down = story.view.footHeight - (sides.calculateBottomPadding() + 8.dp - SNACKBAR_SIDE).roundToPx()
        // From the series on
        val out = maxOf((room - bar.width) / 2, least.roundToPx())
        layout(page, bar.height) {
            bar.placeRelative(start + if (story.isAtEnd) room - out - bar.width else series + out, down)
        }
    }
}

/** What [neiro.ui.SnackbarHost] leaves round a bar. */
private val SNACKBAR_SIDE = 12.dp

/** As [TwoPanelBox] has it: a change there goes here too. */
private fun Density.seriesWidth(page: Int, sides: PaddingValues, direction: LayoutDirection): Int {
    val rest = page - sides.start(direction).roundToPx() - sides.end(direction).roundToPx()
    // Half a pixel goes up, as there
    return ((rest + 1) / 2).coerceAtMost(450.dp.roundToPx())
}

private fun PaddingValues.start(direction: LayoutDirection): Dp = calculateStartPadding(direction)

private fun PaddingValues.end(direction: LayoutDirection): Dp = calculateEndPadding(direction)
