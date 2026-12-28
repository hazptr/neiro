package neiro.tray

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState

/** The list or grid a tray opens in. Positions are in pixels of its content, from under the space at its top. */
interface TrayRows {
    /** Series across, 0 before it is laid out. */
    val span: Int
    val shown: List<Item>

    /** Where what stands over its foot begins. */
    val bottom: Int

    /** From the top of the list itself to where its content begins. */
    val inset: Int
    val isScrolling: Boolean

    fun put(index: Int, offset: Int)

    /** Moves up what it shows by [by] pixels; returns by how much it did, which is less at its ends. */
    fun scroll(by: Float): Float

    class Item(val key: Any, val top: Int, val bottom: Int)

    companion object {
        /** Of [state], where [lead] other items come before the series. */
        fun of(state: ScrollableState, lead: () -> Int = { 0 }): TrayRows =
            if (state is LazyGridState) Grid(state, lead) else Rows(state as LazyListState, lead)
    }

    private class Grid(private val state: LazyGridState, private val lead: () -> Int) : TrayRows {
        override val span get() = state.layoutInfo.maxSpan
        override val shown
            get() = state.layoutInfo.visibleItemsInfo.map { Item(it.key, it.offset.y, it.offset.y + it.size.height) }
        override val bottom get() = state.layoutInfo.run { viewportEndOffset - afterContentPadding }
        override val inset get() = -state.layoutInfo.viewportStartOffset
        override val isScrolling get() = state.isScrollInProgress
        override fun put(index: Int, offset: Int) = state.requestScrollToItem(index + lead(), offset)
        override fun scroll(by: Float) = state.dispatchRawDelta(by)
    }

    private class Rows(private val state: LazyListState, private val lead: () -> Int) : TrayRows {
        override val span get() = if (state.layoutInfo.totalItemsCount == 0) 0 else 1
        override val shown
            get() = state.layoutInfo.visibleItemsInfo.map { Item(it.key, it.offset, it.offset + it.size) }
        override val bottom get() = state.layoutInfo.run { viewportEndOffset - afterContentPadding }
        override val inset get() = -state.layoutInfo.viewportStartOffset
        override val isScrolling get() = state.isScrollInProgress
        override fun put(index: Int, offset: Int) = state.requestScrollToItem(index + lead(), offset)
        override fun scroll(by: Float) = state.dispatchRawDelta(by)
    }
}
