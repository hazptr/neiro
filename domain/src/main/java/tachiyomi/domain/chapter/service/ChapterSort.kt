package tachiyomi.domain.chapter.service

import neiro.chapters.NumberOrder
import tachiyomi.core.common.util.lang.compareToWithCollator
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga

fun getChapterSort(
    manga: Manga,
    all: List<Chapter>,
    sortDescending: Boolean = manga.sortDescending(),
): (
    Chapter,
    Chapter,
) -> Int {
    return when (manga.sorting) {
        Manga.CHAPTER_SORTING_SOURCE -> when (sortDescending) {
            true -> { c1, c2 -> compareSourceOrder(c1, c2) }
            false -> { c1, c2 -> compareSourceOrder(c2, c1) }
        }
        Manga.CHAPTER_SORTING_NUMBER -> when (sortDescending) {
            true -> NumberOrder.of(all).let { order -> { c1, c2 -> order.compare(c2, c1) } }
            false -> NumberOrder.of(all).let { order -> { c1, c2 -> order.compare(c1, c2) } }
        }
        Manga.CHAPTER_SORTING_UPLOAD_DATE -> when (sortDescending) {
            true -> { c1, c2 -> compareValues(c2.dateUpload, c1.dateUpload) }
            false -> { c1, c2 -> compareValues(c1.dateUpload, c2.dateUpload) }
        }
        Manga.CHAPTER_SORTING_ALPHABET -> when (sortDescending) {
            true -> { c1, c2 -> c2.name.compareToWithCollator(c1.name) }
            false -> { c1, c2 -> c1.name.compareToWithCollator(c2.name) }
        }
        else -> throw NotImplementedError("Invalid chapter sorting method: ${manga.sorting}")
    }
}

/**
 * Newest first by source order. Neiro: chapters the source no longer lists share their neighbour's order, so ties go
 * by number, then by fetch date, the same way in both directions.
 */
private fun compareSourceOrder(c1: Chapter, c2: Chapter): Int {
    val order = c1.sourceOrder.compareTo(c2.sourceOrder)
    if (order != 0) return order
    val number = compareValues(c2.number, c1.number)
    return if (number != 0) number else c2.dateFetch.compareTo(c1.dateFetch)
}
