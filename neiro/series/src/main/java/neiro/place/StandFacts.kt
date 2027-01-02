package neiro.place

import neiro.live.isSold
import neiro.uploads.ChapterListFilter
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ContentAccess
import tachiyomi.domain.manga.model.Manga
import kotlin.time.Instant

/**
 * A chapter in History: when it was last open and for how long in all (0 when unknown), in milliseconds. [moved] when a
 * page of it is known to have been turned, or its strip scrolled.
 */
data class ReadMark(val chapterId: Long, val at: Long, val duration: Long, val moved: Boolean = false)

/** What decides where the user is in [manga]. */
class StandFacts(
    val manga: Manga,
    /** Its chapters without the groups the reader hid. */
    val listed: List<Chapter>,
    /** With those. */
    val all: List<Chapter> = listed,
    /** Its History, newest first. */
    val marks: List<ReadMark> = emptyList(),
    /** What its list goes by. */
    val settings: ChapterListFilter.Settings,
    /** The ids of the downloaded chapters, at least of those that are [sold], or of all with [onlyDownloaded]. */
    val downloaded: Set<Long> = emptySet(),
    /** Whether only downloaded chapters may be read. */
    val onlyDownloaded: Boolean = false,
) {
    internal fun place(through: ReadThrough): Place = Place.of(through, downloaded.takeIf { onlyDownloaded })

    /** The chapters to read next, each once: from where the user is, or from the start, as far as they can be read. */
    fun ahead(now: Instant): List<Chapter> = place(ReadThrough.of(this, now)).ahead

    /**
     * The chapter someone goes on with who last had [chapterId] open, whatever they had open before: that one until
     * it's finished, then the next unread one. Reading it all again it is the one that follows, read or not.
     */
    fun after(chapterId: Long, now: Instant): Chapter? {
        val mark = ReadMark(chapterId, at = 0, duration = 0, moved = true)
        val through = ReadThrough.of(
            StandFacts(manga, listed, all, listOf(mark), settings, downloaded, onlyDownloaded),
            now,
        )
        val last = through.opened.firstOrNull()?.second ?: return null
        val place = Place.at(last, through, downloaded.takeIf { onlyDownloaded })
        place.target?.let { return it.takeUnless { place.isMissing } }
        return through.shown.dropWhile { it.id != last.id }
            .filter { numberOrId(it) != numberOrId(last) && (!onlyDownloaded || it.id in downloaded) }
            .firstOrNull()?.takeIf { it.read }
    }

    /** The chapters round where the user is, to start from another. */
    fun near(now: Instant): NearChapters {
        val through = ReadThrough.of(this, now)
        val place = place(through)
        val chapters = through.shown.groupBy(::numberOrId).values.toList()
        val id = (place.goesOn ?: place.anchor)?.id
        val at = chapters.indexOfFirst { uploads -> uploads.any { it.id == id } }.coerceAtLeast(0)
        return NearChapters(
            chapters = chapters.subList(
                fromIndex = (at - NEAR_BEFORE).coerceAtLeast(0),
                toIndex = (at + NEAR_AFTER + 1).coerceAtMost(chapters.size),
            ).flatten(),
            here = place.goesOn?.id,
        )
    }

    /** When the next of the locked chapters opens, if any source says. */
    internal fun nextOpening(now: Instant): Instant? = listed
        .mapNotNull { chapter ->
            (chapter.contentAccess as? ContentAccess.Scheduled)?.takeIf { !chapter.read }?.unlockAt
        }
        .filter { it > now }
        .minOrNull()

    companion object {
        private const val NEAR_BEFORE = 3
        private const val NEAR_AFTER = 6

        /** Those of [chapters] that can be read only if they are on the device. */
        fun sold(chapters: List<Chapter>, now: Instant): List<Chapter> = chapters.filter { !it.read && it.isSold(now) }
    }
}

/** A few [chapters] before the user's place and more after it, in reading order with all their uploads, and the id of the one there. */
class NearChapters(val chapters: List<Chapter>, val here: Long?)
