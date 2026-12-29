package neiro.look

import androidx.compose.foundation.lazy.LazyListLayoutInfo
import kotlin.math.ceil

/**
 * Rows of a list that open and shut, of which the first [rows] are listed on the way: from the row [first] to the row
 * [after] them. They are about [guess] pixels high.
 */
internal class FoldPart private constructor(
    val rows: Int,
    private val first: Any,
    private val after: Any,
    private val firstIndex: Int,
    private val guess: Int,
    private var known: Int,
    share: Float,
) : ListUnfolds.Part(share) {

    override fun height(list: ListUnfolds): Int {
        val info = list.info ?: return known
        val top = info.itemOf(first)
        val end = info.itemOf(after)
        if (top != null && end != null) {
            known = end.offset - top.offset
        } else if (known == 0 && top != null) {
            // It goes on under what is laid out
            return info.viewportEndOffset - top.offset + info.viewportSize.height / 3
        }
        return if (known > 0) known else guess
    }

    override fun isOver(index: Int) = index >= rows

    override fun startOf(index: Int, list: ListUnfolds): Int? {
        if (index >= rows) return null
        val info = list.info ?: return 0
        val at = info.visibleItemsInfo.firstOrNull { it.index == firstIndex + index } ?: return 0
        return top(info)?.let { at.offset - it } ?: 0
    }

    private fun top(info: LazyListLayoutInfo): Int? =
        info.itemOf(first)?.offset ?: info.itemOf(after)?.let { it.offset - known }

    companion object {
        /**
         * For [all] the rows there are, on their way in [unfolds]: the first of them is or would be the item [at], and
         * [rest] more follow at least. Null when there is nothing to see of it, or the list is too short without them.
         */
        fun of(
            all: Int,
            first: Any,
            after: Any,
            at: Int,
            rest: Int,
            unfolds: ListUnfolds,
            isOpening: Boolean,
        ): FoldPart? {
            val info = unfolds.info ?: return null
            val least = unfolds.leastRow
            if (least <= 0f) return null
            if (isOpening) {
                // What is seen now has to be under the foot in the end, however low their rows are
                val foot = info.viewportEndOffset - unfolds.room
                val room = info.itemOf(after)?.let { foot - it.offset } ?: 0
                val rows = ceil(room / least).toInt().coerceIn(1, all)
                return FoldPart(rows, first, after, at, (rows * least).toInt(), known = 0, share = 0f)
            }
            val from = info.itemOf(first) ?: return null
            val next = from.index + all
            if (!unfolds.reaches(from.offset, next..<next + rest)) return null
            val seen = info.visibleItemsInfo.filter { it.index in from.index..<next }
            val known = seen.last().run { offset + size } - from.offset
            return FoldPart(seen.size, first, after, at, least.toInt(), known, share = 1f)
        }
    }
}
