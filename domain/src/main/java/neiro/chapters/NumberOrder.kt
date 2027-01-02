package neiro.chapters

import tachiyomi.domain.chapter.model.Chapter

/** The order of chapters by number, in place of Mihon's [Chapter.naturalSort]. */
object NumberOrder {
    /**
     * For a series with the chapters [all]. Volumes come first only if each chapter with a number has one, or one
     * without would stand behind the last volume and be passed over.
     */
    fun of(all: List<Chapter>): Comparator<Chapter> =
        if (all.all { !it.isRecognizedNumber || it.volume.toNumber() >= 0 }) Chapter.naturalSort else plain

    /** Of several series. */
    val plain: Comparator<Chapter> = compareBy({ it.number }, { it.volume })
}
