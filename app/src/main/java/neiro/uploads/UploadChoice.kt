package neiro.uploads

import neiro.downloads.ChapterIdentity
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ContentAccess
import java.util.Locale
import kotlin.time.Clock
import kotlin.time.Instant

/** A chapter of the series: the upload the list shows, and the [others], the next best first. */
data class ChapterCopies(val shown: Chapter, val others: List<Chapter>)

/**
 * Chooses the upload each chapter shows. The first difference decides: the one being opened ([keepId]), the reader's
 * pick, what was read, begun or bookmarked, one that can be read, the group [order], one still on the source, a
 * downloaded one, the language and then the group being read up to there, the group with the most chapters, the
 * site's order. Pure.
 *
 * @property order group names, most preferred first.
 * @property kept a download its source no longer lists.
 * @property downloaded the ids of the downloaded ones among some chapters; asked once.
 * @property language the phone's language.
 */
class UploadChoice(
    private val order: List<String> = emptyList(),
    private val picks: List<UploadPick> = emptyList(),
    private val keepId: Long? = null,
    private val kept: (Chapter) -> Boolean = { false },
    private val downloaded: (List<Chapter>) -> Set<Long> = { emptySet() },
    private val language: String = Locale.getDefault().language,
    private val now: Instant = Clock.System.now(),
) {
    private val ranks = HashMap<String, Int>().apply {
        order.forEachIndexed { index, group -> putIfAbsent(ChapterUploads.normalized(group), index) }
    }

    /** Each of [cells] ([SameChapter.cells], in their order) with the upload to show. */
    fun of(cells: List<List<Chapter>>): List<ChapterCopies> {
        val several = cells.filter { it.size > 1 }.flatten()
        if (several.isEmpty()) return cells.map { ChapterCopies(it.single(), emptyList()) }
        val coverage = HashMap<String, Int>()
        cells.forEach { cell ->
            cell.flatMapTo(HashSet(), ::groups).forEach { coverage[it] = (coverage[it] ?: 0) + 1 }
        }
        val downloads = downloaded(several)
        val pickOf = UploadPicks.Lookup(picks, cells)
        val followed = Followed()
        return cells.map { cell ->
            val sorted = if (cell.size == 1) {
                cell
            } else {
                val pick = pickOf.pick(cell)
                cell.sortedWith(
                    compareBy<Chapter> { it.id != keepId }
                        .thenBy { it.id != pick?.id }
                        .thenBy(::touched)
                        .thenBy { !it.isReadable(now) }
                        .thenBy(::rank)
                        .thenBy(kept)
                        .thenBy { it.id !in downloads }
                        .thenBy { languageRank(it, followed.language) }
                        .thenBy { followed.rank(groups(it)) }
                        .thenByDescending { chapter -> groups(chapter).maxOf { coverage[it] ?: 0 } }
                        .thenBy { it.sourceOrder },
                )
            }
            val shown = sorted.first()
            if (shown.read || shown.lastPageRead > 0 || shown.id == keepId) followed.read(shown, cell)
            ChapterCopies(shown, sorted.drop(1))
        }
    }

    private fun touched(chapter: Chapter): Int = when {
        chapter.read -> 0
        chapter.lastPageRead > 0 -> 1
        chapter.bookmark -> 2
        else -> 3
    }

    private fun rank(chapter: Chapter): Int = groups(chapter).minOf { ranks[it] ?: ranks.size }

    private fun languageRank(chapter: Chapter, followed: String?): Int {
        val own = languageOf(chapter)
        return when {
            own == null -> 2
            own == followed -> 0
            own == language -> 1
            else -> 3
        }
    }

    /**
     * The groups the reader follows, first the one to go on with. Reading another group's upload of a chapter that one
     * has too is a choice, which puts the other first; reading it for want of theirs only puts it next.
     */
    private class Followed {
        private val groups = ArrayList<String>()
        var language: String? = null
            private set

        fun rank(uploaders: Collection<String>): Int =
            uploaders.minOf { group -> groups.indexOf(group).takeIf { it >= 0 } ?: groups.size }

        fun read(shown: Chapter, cell: List<Chapter>) {
            languageOf(shown)?.let { language = it }
            val read = groups(shown)
            val first = groups.firstOrNull()
            if (first in read) return
            groups.removeAll(read.toSet())
            val hadChoice = first == null || cell.any { first in groups(it) }
            groups.addAll(if (hadChoice) 0 else 1, read)
        }
    }

    private companion object {
        /** [chapter]'s groups by name, [ChapterUploads.UNKNOWN] for none. */
        fun groups(chapter: Chapter): List<String> =
            ChapterUploads.filterGroupsOf(chapter).map(ChapterUploads::normalized)

        fun languageOf(chapter: Chapter): String? = ChapterIdentity.languageOf(chapter, null)?.substringBefore('-')
    }
}

/** Whether the source serves this chapter now: not locked, nor scheduled for later than [now]. */
internal fun Chapter.isReadable(now: Instant = Clock.System.now()): Boolean = when (val access = contentAccess) {
    ContentAccess.Open, ContentAccess.Unlocked -> true
    ContentAccess.Locked -> false
    is ContentAccess.Scheduled -> access.unlockAt <= now
}
