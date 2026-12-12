package neiro.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration

/**
 * Keeps the layout at least as tall as it has been since the screen last changed size, and as tall as it may be while
 * [fill] holds. Both apply when measuring, so neither costs a recomposition.
 */
@Composable
internal fun Modifier.heightLock(fill: State<Boolean>): Modifier {
    val configuration = LocalConfiguration.current
    val tallest = remember(configuration.screenWidthDp, configuration.screenHeightDp) { intArrayOf(0) }
    return layout { measurable, constraints ->
        val minHeight = if (fill.value && constraints.hasBoundedHeight) {
            constraints.maxHeight
        } else {
            tallest[0].coerceIn(constraints.minHeight, constraints.maxHeight)
        }
        val placeable = measurable.measure(constraints.copy(minHeight = minHeight))
        tallest[0] = maxOf(tallest[0], placeable.height)
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }
}
