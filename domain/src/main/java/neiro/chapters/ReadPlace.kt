package neiro.chapters

import tachiyomi.domain.chapter.model.Chapter

/** How far a series is read, as Mihon counts: up to the first chapter left out. */
object ReadPlace {
    fun of(chapters: List<Chapter>): Double = ofNumbers(chapters.map { it.chapterNumber to it.read })

    /** [of] chapters by their numbers, each with whether it is read. */
    fun ofNumbers(chapters: List<Pair<Double, Boolean>>): Double = chapters
        .filter { (number, _) -> number >= 0 }
        .groupBy({ it.first }, { it.second })
        .toSortedMap()
        .entries
        .takeWhile { (_, read) -> true in read }
        .lastOrNull()?.key ?: 0.0
}
