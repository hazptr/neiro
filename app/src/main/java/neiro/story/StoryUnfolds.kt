package neiro.story

import eu.kanade.tachiyomi.ui.manga.ChapterList
import neiro.look.ListUnfolds
import neiro.look.UnfoldPlace
import neiro.look.itemOf
import kotlin.math.ceil

// What unfolds on the series page

/** The uploads with the [ids], under their chapter. */
internal class UploadsPart(
    val ids: Set<Long>,
    private val place: UnfoldPlace,
    share: Float,
) : ListUnfolds.Part(share) {
    override fun height(list: ListUnfolds) = place.height

    override fun top(list: ListUnfolds) = list.place?.let(place::topIn)
}

/**
 * The chapters before your place, of which the first [rows] are listed on the way: from the row [first] to the row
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
        /** On its way in [unfolds]; null when there is nothing to see of it. */
        fun of(chapters: StoryList, unfolds: ListUnfolds, isOpening: Boolean): FoldPart? {
            if (chapters.rows == 0) return null
            val info = unfolds.info ?: return null
            val first = chapters.ordered.first().rowKey
            val after = chapters.ordered[chapters.rows].rowKey
            val least = unfolds.leastRow
            if (least <= 0f) return null
            if (isOpening) {
                // What is seen now has to be under the foot in the end, however low their rows are
                val foot = info.viewportEndOffset - unfolds.room
                val room = info.itemOf(after)?.let { foot - it.offset } ?: 0
                val rows = ceil(room / least).toInt().coerceIn(1, chapters.rows)
                return FoldPart(rows, first, after, (rows * least).toInt(), known = 0, share = 0f)
            }
            val from = info.itemOf(first)
            val seen = info.visibleItemsInfo.filter {
                from != null &&
                    it.index in from.index..<from.index + chapters.rows
            }
            val rows = seen.size.coerceAtLeast(1)
            val known = if (from == null) 0 else seen.last().run { offset + size } - from.offset
            return FoldPart(rows, first, after, least.toInt(), known, share = 1f)
        }

        /** As Mihon's list has them. */
        private val ChapterList.rowKey: Any
            get() = when (this) {
                is ChapterList.MissingCount -> "missing-count-$id"
                is ChapterList.Item -> "chapter-$id"
            }
    }
}
