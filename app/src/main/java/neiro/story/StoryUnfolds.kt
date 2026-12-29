package neiro.story

import androidx.compose.foundation.lazy.LazyListScope
import eu.kanade.tachiyomi.ui.manga.ChapterList
import neiro.look.FoldPart
import neiro.look.ListUnfolds
import neiro.look.UnfoldPlace
import neiro.look.UnfoldingRows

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
 * The chapters before your place, on their way in [unfolds], where the chapters begin with the item [at]; null as
 * [FoldPart.of] has it.
 */
internal fun StoryList.foldPart(unfolds: ListUnfolds, at: Int, isOpening: Boolean): FoldPart? =
    if (rows == 0) {
        null
    } else {
        FoldPart.of(rows, ordered.first().rowKey, ordered[rows].rowKey, at, ordered.size - rows, unfolds, isOpening)
    }

/** As Mihon's list has them. */
private val Long.rowKey get() = "chapter-$this"
private val ChapterList.rowKey: Any
    get() = when (this) {
        is ChapterList.MissingCount -> "missing-count-$id"
        is ChapterList.Item -> id.rowKey
    }
