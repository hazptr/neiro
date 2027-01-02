package neiro.uploads

import mihon.core.common.MangaOrdinal
import tachiyomi.domain.chapter.model.Chapter

/**
 * What the reader takes for the same chapter: what it skips, marks as read along with one and deletes along with one. It
 * goes by Mihon's number and volume alone ([Chapter.isDuplicateOf]), so it isn't [SameChapter], by which the list folds
 * uploads: a second part, an extra or another season under the same number is the same chapter here. `docs/series.md` has
 * all the differences.
 */
object SameNumber {

    /** The others of [chapters] that are the same chapter as [chapter]. */
    fun others(chapters: List<Chapter>, chapter: Chapter): List<Chapter> =
        chapters.filter { it.id != chapter.id && it.isDuplicateOf(chapter) }

    /**
     * [chapters] with each chapter once, where its first upload stands: [beside] itself, or else one by the same groups, or
     * else the first. One without a volume is the same as one of any volume, so uploads are one chapter only if each is
     * the same as all the others.
     */
    fun once(chapters: List<Chapter>, beside: Chapter): List<Chapter> {
        val found = ArrayList<MutableList<Chapter>>()
        val byNumber = HashMap<MangaOrdinal?, MutableList<MutableList<Chapter>>>()
        chapters.forEach { chapter ->
            val sameNumber = byNumber.getOrPut(chapter.number, ::ArrayList)
            val uploads = sameNumber.firstOrNull { it.all(chapter::isDuplicateOf) }
                ?: ArrayList<Chapter>().also {
                    sameNumber += it
                    found += it
                }
            uploads += chapter
        }
        return found.map { uploads ->
            uploads.firstOrNull { it.id == beside.id }
                ?: uploads.firstOrNull { it.scanlator == beside.scanlator }
                ?: uploads.first()
        }
    }
}
