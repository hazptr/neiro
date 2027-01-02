package neiro.uploads

import mihon.core.common.MangaOrdinal
import tachiyomi.domain.chapter.model.Chapter

/**
 * Which chapters of a series are the same one in the reader: what it skips, marks as read along with one and deletes along
 * with one. They are uploads of one chapter in the list too ([SameChapter]). As a wrong answer costs a download here, a
 * doubt the list leaves open is enough to keep two apart: see [Kind]. [chapters] are all there are, [keptUrls] as in
 * [ChapterListFilter.Settings].
 */
class Duplicates(private val chapters: List<Chapter>, keptUrls: Set<String>) {

    private val cellOf: Map<Long, Int> = SameChapter.cells(chapters) { it.url in keptUrls }
        .flatMapIndexed { index, cell -> cell.map { it.id to index } }
        .toMap()

    /** The others that are the same chapter as [chapter]. */
    fun others(chapter: Chapter): List<Chapter> = chapters.filter { it.id != chapter.id && isSame(it, chapter) }

    /**
     * [listed], some of them, with each chapter once, where its first upload stands: [beside] itself, or else one by the
     * same groups, or else the first. One without a volume is the same as one of any volume, so uploads are one chapter
     * only if each is the same as all the others.
     */
    fun once(listed: List<Chapter>, beside: Chapter): List<Chapter> {
        val found = ArrayList<MutableList<Chapter>>()
        val byNumber = HashMap<MangaOrdinal?, MutableList<MutableList<Chapter>>>()
        listed.forEach { chapter ->
            val sameNumber = byNumber.getOrPut(chapter.number, ::ArrayList)
            val uploads = sameNumber.firstOrNull { it.all { other -> isSame(chapter, other) } }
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

    private fun isSame(a: Chapter, b: Chapter): Boolean = a.isDuplicateOf(b) &&
        cellOf[a.id].let { it != null && it == cellOf[b.id] } &&
        Kind.of(a) == Kind.of(b)

    /** What a name says beside the number: its [season], and whether it is an extra whose number the name leaves out. */
    private data class Kind(val season: String?, val isExtra: Boolean) {
        companion object {
            fun of(chapter: Chapter): Kind {
                val name = chapter.name.lowercase()
                return Kind(
                    season = SEASON.find(name)?.groupValues?.drop(1)?.first { it.isNotEmpty() }?.trimStart('0'),
                    isExtra = EXTRA in name && chapter.number?.whole?.let { it !in name } == true,
                )
            }
        }
    }

    private companion object {
        /** "Season 2", "S2 Ep. 5", "2nd season". */
        val SEASON = Regex("(?<!\\p{L})(?:(?:season|saison|temporada)\\s*|s)(\\d+)|(\\d+)(?:st|nd|rd|th) season")
        val EXTRA = Regex("(?<!\\p{L})(?:extra|omake|special|bonus|side ?story)(?!\\p{L})")
    }
}
