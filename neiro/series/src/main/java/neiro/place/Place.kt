package neiro.place

import neiro.chapters.chapterNumber
import neiro.chapters.isRecognizedNumber
import neiro.library.ContinueChapter
import neiro.live.firstFree
import neiro.live.isLocked
import neiro.uploads.SameChapter
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ContentAccess
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * A chapter in History: when it was last open and for how long in all (0 when unknown), in milliseconds. [moved] when a
 * page of it is known to have been turned, or its strip scrolled.
 */
data class ReadMark(val chapterId: Long, val at: Long, val duration: Long, val moved: Boolean = false)

/** The chapter that comes next is locked until it [opens]; null when its source doesn't say. */
data class Lock(val opens: Instant?)

/** Where the user is in a series. With the next chapter locked there is nothing to go on with, whatever is open behind it. */
data class Place(
    /** The chapter that says where they are: the last one really read. Null when nothing was. */
    val anchor: Chapter? = null,
    /** The chapter to go on with, from [anchor] on. Null at the end of the series, before its start, or at a [lock]. */
    val next: Chapter? = null,
    /** The unread chapters from [next] on, or from [first] on when nothing was read, in reading order: up to a locked one. */
    val ahead: List<Chapter> = emptyList(),
    /**
     * With Downloaded only on, the downloaded unread chapters from [next] on, or all downloaded ones without a [next];
     * null with it off.
     */
    val downloaded: List<Chapter>? = null,
    /** How many of the series' chapters are read. */
    val readCount: Int = 0,
    /** The chapter to start the series with, whatever was read. */
    val first: Chapter? = null,
    /** All listed chapters, in reading order. */
    private val shown: List<Chapter> = emptyList(),
    /** What a chapter of the series usually takes, in milliseconds; null while too few were read to tell. */
    val pace: Long? = null,
    /** Why there is no [next] though the series goes on. */
    val lock: Lock? = null,
) {
    /** The chapter reading goes on with, or starts with. Null at the end of the series. */
    val goesOn: Chapter? get() = next ?: first.takeIf { anchor == null }

    /** Whether nothing comes after the last chapter read, not even a locked one. */
    val isReadToEnd: Boolean get() = anchor != null && next == null && lock == null

    /** The chapters round this place, in reading order: a few before it and more after it, with all their uploads. */
    fun near(): List<Chapter> {
        val chapters = shown.groupBy(::numberOrId).values.toList()
        val id = (goesOn ?: anchor)?.id
        val at = chapters.indexOfFirst { uploads -> uploads.any { it.id == id } }.coerceAtLeast(0)
        return chapters.subList(
            fromIndex = (at - NEAR_BEFORE).coerceAtLeast(0),
            toIndex = (at + NEAR_AFTER + 1).coerceAtMost(chapters.size),
        ).flatten()
    }

    /** Whether [next] was left halfway. */
    val halfway: Boolean get() = next != null && next.lastPageRead > 0

    /** Whether a picture of the chapter [chapterId] shows this place. */
    fun isAt(chapterId: Long): Boolean = chapterId == next?.id || chapterId == target?.id

    /** The chapter Continue opens: [next], or the first downloaded one from there on when only those may be read. */
    val target: Chapter? get() = next?.let { downloaded?.firstOrNull() ?: it }

    /** Whether only downloaded chapters may be read and there is none to go on with. */
    val isMissing: Boolean get() = downloaded?.isEmpty() == true

    /** This place when only the chapters with an id in [ids] may be read, of those listed in [shown]; all with null. */
    fun within(shown: List<Chapter>, ids: Set<Long>?): Place {
        if (ids == null) return this
        val from = if (next == null) shown else shown.dropWhile { it.id != next.id }.filter { !it.read }
        return copy(downloaded = from.filter { it.id in ids }.distinctBy(::numberOrId))
    }

    companion object {
        /**
         * The place in a series with the listed chapters [shown] in reading order, [all] of its chapters and its
         * History [marks], newest first. It ends before the first chapter that is locked at [now] in all its
         * [shown] uploads. One with progress or among those [held], by id, isn't: on the device, or with a page turned.
         *
         * A chapter only opened doesn't move it: one that isn't finished counts when a page was turned or its strip
         * scrolled. Where that isn't known (read before Home was here, or restored from a backup) it counts with
         * progress and [MIN_READING] of reading: a strip has progress as soon as it opens. Nor does peeking: an unfinished chapter counts only with fewer than [PEEK] unread ones
         * between the last finished one and it. Looking back into a finished chapter keeps a chapter left halfway
         * further on.
         */
        fun of(shown: List<Chapter>, all: List<Chapter>, marks: List<ReadMark>, now: Instant, held: Set<Long>): Place {
            val first = firstFree(shown, now, held)
            val locks = Locks.of(shown, all, now, held)
            val chapters = all.associateBy { it.id }
            val position = shown.withIndex().associate { (index, chapter) -> chapter.id to index }
            val opened = marks.mapNotNull { mark -> chapters[mark.chapterId]?.let { mark to it } }
            val furthest = shown.lastOrNull { it.read }
            val finished = opened.firstOrNull { (_, chapter) -> chapter.read }?.second ?: furthest

            fun isPeek(chapter: Chapter): Boolean {
                val from = finished?.let { position[it.id] } ?: return false
                val to = position[chapter.id] ?: return false
                if (to <= from) return false
                return shown.subList(from + 1, to).filter { !it.read }.distinctBy(::numberOrId).size >= PEEK
            }

            val counted = opened.filter { (mark, chapter) ->
                chapter.read || (
                    !isPeek(chapter) && (
                        mark.moved || (
                            chapter.lastPageRead > 0 &&
                                (mark.duration == 0L || mark.duration >= MIN_READING.inWholeMilliseconds)
                            )
                        )
                    )
            }.map { it.second }
            val last = counted.firstOrNull() ?: finished
                ?: return Place(first = first, ahead = first?.let { locks.openFrom(it) }.orEmpty(), shown = shown)
            val lastPosition = position[last.id]
            val halfway = counted.firstOrNull { !it.read }
                ?.takeIf { last.read && lastPosition != null && (position[it.id] ?: -1) > lastPosition }
            val anchor = halfway ?: last

            val unread = ContinueChapter.of(shown, all, anchor.id, anchor.chapterNumber)
            val ahead = unread?.let { locks.openFrom(it) }.orEmpty()
            val next = ahead.firstOrNull()
            return Place(
                anchor,
                next,
                ahead,
                readCount = all.count {
                    it.read
                },
                first = first,
                shown = shown,
                pace = pace(opened),
                lock = if (unread != null && next == null) locks.at(unread) else null,
            )
        }

        /** The median of the last chapters read to their end; a reader left open or a chapter skipped through isn't one. */
        private fun pace(opened: List<Pair<ReadMark, Chapter>>): Long? {
            val times = opened
                .filter { (mark, chapter) ->
                    chapter.read && mark.duration in MIN_READING.inWholeMilliseconds..MAX_READING.inWholeMilliseconds
                }
                .take(PACED_MOST)
                .map { (mark, _) -> mark.duration }
                .sorted()
            if (times.size < PACED_LEAST) return null
            return (times[(times.size - 1) / 2] + times[times.size / 2]) / 2
        }

        /** Less than this isn't reading: a look at the first pages, or the wrong chapter. */
        private val MIN_READING = 15.seconds
        private val MAX_READING = 1.hours
        private const val PACED_LEAST = 3
        private const val PACED_MOST = 9
        private const val PEEK = 3
        private const val NEAR_BEFORE = 3
        private const val NEAR_AFTER = 6
    }
}

/** What of the [shown] chapters can be read: those in [instead] are locked, and have the open upload to read, if any. */
private class Locks(private val shown: List<Chapter>, private val instead: Map<Long, Chapter?>) {

    /** The unread chapters from [from] on, each in an open upload, up to the first that has none. */
    fun openFrom(from: Chapter): List<Chapter> = shown.asSequence()
        .dropWhile { it.id != from.id }
        .filter { !it.read }
        .map { if (it.id in instead) instead[it.id] else it }
        .takeWhile { it != null }
        .filterNotNull()
        // Another upload of it was read
        .filter { !it.read }
        .distinctBy(::numberOrId)
        .toList()

    /** The lock of [chapter], until the first of its uploads opens. */
    fun at(chapter: Chapter): Lock = Lock(
        shown.filter { it.id in instead && numberOrId(it) == numberOrId(chapter) }
            .mapNotNull { (it.contentAccess as? ContentAccess.Scheduled)?.unlockAt }
            .minOrNull(),
    )

    companion object {
        fun of(shown: List<Chapter>, all: List<Chapter>, now: Instant, held: Set<Long>): Locks {
            val locked = shown.filter { !it.read && it.isLocked(now, held) }.mapTo(HashSet()) { it.id }
            if (locked.isEmpty()) return Locks(shown, emptyMap())
            val open = shown.mapNotNullTo(HashSet()) { chapter -> chapter.id.takeIf { it !in locked } }
            val instead = HashMap<Long, Chapter?>()
            SameChapter.cells(all).forEach { cell ->
                val other = cell.firstOrNull { it.read } ?: cell.firstOrNull { it.id in open }
                cell.forEach { if (it.id in locked) instead[it.id] = other }
            }
            return Locks(shown, instead)
        }
    }
}

/** Uploads of a chapter count once. */
fun numberOrId(chapter: Chapter): Any = if (chapter.isRecognizedNumber) chapter.chapterNumber else "id ${chapter.id}"
