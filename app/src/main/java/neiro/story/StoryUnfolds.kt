package neiro.story

import eu.kanade.tachiyomi.ui.manga.ChapterList
import neiro.look.FoldPart
import neiro.look.ListUnfolds
import neiro.look.UnfoldPlace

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

/** The chapters before your place, on their way in [unfolds]; null when there is nothing to see of it. */
internal fun StoryList.foldPart(unfolds: ListUnfolds, isOpening: Boolean): FoldPart? =
    if (rows == 0) null else FoldPart.of(rows, ordered.first().rowKey, ordered[rows].rowKey, unfolds, isOpening)

/** As Mihon's list has them. */
private val ChapterList.rowKey: Any
    get() = when (this) {
        is ChapterList.MissingCount -> "missing-count-$id"
        is ChapterList.Item -> "chapter-$id"
    }
