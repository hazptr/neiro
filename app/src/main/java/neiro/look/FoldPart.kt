package neiro.look

import kotlin.math.ceil

/**
 * Rows of a list that open and shut, of which the first [rows] are listed on the way: from the row [first] to the row
 * [after] them. They are about [guess] pixels high.
 */
internal class FoldPart private constructor(
    val rows: Int,
    private val first: Any,
    private val after: Any,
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

    override fun top(list: ListUnfolds): Float? {
        val info = list.info ?: return null
        val top = info.itemOf(first)?.offset ?: info.itemOf(after)?.let { it.offset - known } ?: return null
        return (top - info.viewportStartOffset).toFloat()
    }

    companion object {
        /** For [all] the rows there are, on their way in [unfolds]; null when there is nothing to see of it. */
        fun of(all: Int, first: Any, after: Any, unfolds: ListUnfolds, isOpening: Boolean): FoldPart? {
            val info = unfolds.info ?: return null
            val least = unfolds.leastRow
            if (least <= 0f) return null
            if (isOpening) {
                // What is seen now has to be under the foot in the end, however low their rows are
                val foot = info.viewportEndOffset - unfolds.room
                val room = info.itemOf(after)?.let { foot - it.offset } ?: 0
                val rows = ceil(room / least).toInt().coerceIn(1, all)
                return FoldPart(rows, first, after, (rows * least).toInt(), known = 0, share = 0f)
            }
            val from = info.itemOf(first)
            val seen = info.visibleItemsInfo.filter {
                from != null &&
                    it.index in from.index..<from.index + all
            }
            val rows = seen.size.coerceAtLeast(1)
            val known = if (from == null) 0 else seen.last().run { offset + size } - from.offset
            return FoldPart(rows, first, after, least.toInt(), known, share = 1f)
        }
    }
}
