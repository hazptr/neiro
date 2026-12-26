package neiro.downloads

import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ChapterUpdate
import kotlin.math.abs

/**
 * The decisions of a chapter refresh about the chapters the source no longer lists that need no files or database.
 * Pure, so they are tested apart from both.
 */
internal object NotOnSourcePlan {

    /**
     * The renames that may go ahead: [newNames] maps each pair's old chapter to the folder name its download would get,
     * and a name that two pairs would take or that [existing] (the series folder's entries, any case) already has drops
     * the pair, so a rename never lands on another download.
     */
    fun withoutCollisions(newNames: Map<Chapter, String>, existing: Set<String>): Set<Chapter> {
        val taken = newNames.values.groupingBy { it.lowercase() }.eachCount()
        val existingLower = existing.mapTo(HashSet()) { it.lowercase() }
        return newNames.filter { (_, name) ->
            taken.getValue(name.lowercase()) == 1 &&
                name.lowercase() !in existingLower
        }
            .keys
    }

    /**
     * The source order a kept chapter takes: that of the listed chapter nearest to it by number (same volume when any
     * listed chapter shares it), so it sits next to that chapter; ties within an order are settled by number. Null
     * when it has no number or nothing listed has one.
     */
    fun keptOrder(kept: Chapter, listed: List<Chapter>): Long? {
        if (!kept.isRecognizedNumber) return null
        val numbered = listed.filter { it.isRecognizedNumber }
        val volume = volumeOf(kept)
        val candidates = numbered.filter { volumeOf(it) == volume }.ifEmpty { numbered }
        return candidates
            .minWithOrNull(compareBy({ abs(it.chapterNumber - kept.chapterNumber) }, { it.sourceOrder }))
            ?.sourceOrder
    }

    /**
     * The source order of a kept chapter [keptOrder] can't place: it stays under the listed chapter right above it.
     * [orders] holds each listed chapter's order before and after this refresh; the kept row was under the one whose
     * old order is [order] or the nearest above it (lower), and takes that chapter's new order, so it moves along when
     * new chapters come. With nothing above, it takes the order right above the one below it (-1 at the very top), so
     * it stays above that chapter and under any newer one. Null when nothing is listed.
     */
    fun anchoredOrder(order: Long, orders: List<Pair<Long, Long>>): Long? {
        val above = orders.filter { (old, _) -> old <= order }.maxByOrNull { (old, _) -> old }
        if (above != null) return above.second
        return orders.minByOrNull { (old, _) -> old }?.let { (_, new) -> new - 1 }
    }

    /**
     * What [onto] takes of the state of the row or download that becomes it, as Mihon's migration carries chapters:
     * [read] and [bookmark] added, never taken away, and [page] only forward and only when neither is read. Null when
     * it has all of it.
     */
    fun carried(onto: Chapter, read: Boolean, bookmark: Boolean, page: Int): ChapterUpdate? {
        val newRead = read && !onto.read
        val newBookmark = bookmark && !onto.bookmark
        val newPage = !read && !onto.read && page > onto.lastPageRead
        if (!newRead && !newBookmark && !newPage) return null
        return ChapterUpdate(onto.id) {
            if (newRead) this.read = true
            if (newBookmark) this.bookmark = true
            if (newPage) lastPageRead = page
        }
    }

    private fun volumeOf(chapter: Chapter) = ChapterIdentity.volumeOf(chapter)
}
