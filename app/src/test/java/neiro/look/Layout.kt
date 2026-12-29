package neiro.look

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.ui.unit.IntSize

/** What is seen of a list that ends at [viewportEndOffset]. */
internal class Layout(
    override val visibleItemsInfo: List<Item>,
    override val viewportEndOffset: Int,
) : LazyListLayoutInfo {
    override val viewportStartOffset = 0
    override val totalItemsCount get() = visibleItemsInfo.size
    override val viewportSize = IntSize(400, viewportEndOffset)
    override val orientation = Orientation.Vertical
    override val reverseLayout = false
    override val beforeContentPadding = 0
    override val afterContentPadding = 0
    override val mainAxisItemSpacing = 0
}

internal class Item(
    override val index: Int,
    override val offset: Int,
    override val size: Int,
    override val key: Any = index,
) : LazyListItemInfo {
    override val contentType: Any? = null
}
