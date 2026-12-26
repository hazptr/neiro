package neiro.scroll

import androidx.compose.runtime.Stable

/** What a long list says to the finger on its scroller. */
@Stable
class ScrollLabels(
    /** What covers the list's upper edge, in pixels; null: as much as its padding there. */
    val covered: (() -> Int)? = null,
    /** The index of the row the reader is at, null for none. */
    val place: () -> Int? = { null },
    /** Where in the list the row with this key is, null for nothing to say. Asked while scrolling. */
    val label: (key: Any) -> String?,
)
