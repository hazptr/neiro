package neiro.story

import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListScope
import eu.kanade.tachiyomi.ui.manga.ChapterList
import neiro.look.ListUnfolds
import neiro.look.UnfoldPlace
import neiro.look.UnfoldingRows
import neiro.look.itemOf
import kotlin.math.ceil

// What unfolds on the series page

/** Takes the chapters of [story] into [list]: its rows move while something unfolds among them. */
fun unfolding(list: LazyListScope, story: Story): LazyListScope = UnfoldingRows(list, story.view.unfolds)

/** The uploads with the [ids], under their chapter in the row at [row]. */
internal class UploadsPart(
    val ids: Set<Long>,
    private val row: Int,
    private val place: UnfoldPlace,
    share: Float,
) : ListUnfolds.Part(share) {
    override fun height(list: ListUnfolds) = place.height

    override fun isOver(index: Int) = index > row

    companion object {
        /** On its way in [unfolds]; null when that wouldn't be seen, or its [chapters] don't fill the screen without them. */
        fun of(
            ids: Set<Long>,
            place: UnfoldPlace,
            unfolds: ListUnfolds,
            chapters: IntRange,
            isOpening: Boolean,
        ): UploadsPart? {
            val seen = unfolds.info?.visibleItemsInfo?.firstOrNull { item -> ids.any { it.rowKey == item.key } }
                ?: return null
            if (!isOpening) {
                val top = seen.offset + seen.size - place.height
                if (!unfolds.reaches(top, seen.index + 1..chapters.last)) return null
            }
            return UploadsPart(ids, seen.index - chapters.first, place, if (isOpening) 0f else 1f)
        }
    }
}

/**
 * The chapters before your place, of which the first [rows] are listed on the way: from the row [first] to the row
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
         * On its way in [unfolds], where the chapters begin with the item [at]; null when there is nothing to see of it, or
         * the list is too short without them.
         */
        fun of(chapters: StoryList, unfolds: ListUnfolds, at: Int, isOpening: Boolean): FoldPart? {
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
                return FoldPart(rows, first, after, at, (rows * least).toInt(), known = 0, share = 0f)
            }
            val from = info.itemOf(first) ?: return null
            val next = from.index + chapters.rows
            if (!unfolds.reaches(from.offset, next..<from.index + chapters.ordered.size)) return null
            val seen = info.visibleItemsInfo.filter { it.index in from.index..<next }
            val known = seen.last().run { offset + size } - from.offset
            return FoldPart(seen.size, first, after, at, least.toInt(), known, share = 1f)
        }
    }
}

/** As Mihon's list has them. */
private val Long.rowKey get() = "chapter-$this"
private val ChapterList.rowKey: Any
    get() = when (this) {
        is ChapterList.MissingCount -> "missing-count-$id"
        is ChapterList.Item -> id.rowKey
    }
