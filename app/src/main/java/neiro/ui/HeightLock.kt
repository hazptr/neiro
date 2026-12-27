package neiro.ui

import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout

/** Keeps the layout as tall as it may be while [fill] holds. Applies when measuring, so it costs no recomposition. */
internal fun Modifier.heightLock(fill: State<Boolean>): Modifier = layout { measurable, constraints ->
    val isFull = fill.value && constraints.hasBoundedHeight
    val placeable = measurable.measure(
        if (isFull) constraints.copy(minHeight = constraints.maxHeight) else constraints,
    )
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}
