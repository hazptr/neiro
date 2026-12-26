package neiro.look

import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout

/**
 * Leaves what is in it as it was while the window has no size: Android measures one at 0 by 0 when it changes from a
 * tablet's to a phone's. The insets are there already, so sizes worked out from the room left would be below zero.
 */
fun Modifier.waitsForWindow(): Modifier = layout { measurable, constraints ->
    if (constraints.maxWidth == 0 || constraints.maxHeight == 0) return@layout layout(0, 0) {}
    val placeable = measurable.measure(constraints)
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}
