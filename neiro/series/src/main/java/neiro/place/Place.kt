package neiro.place

import neiro.chapters.chapterNumber
import neiro.library.ContinueChapter
import neiro.live.firstFree
import tachiyomi.domain.chapter.model.Chapter
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** The chapter that comes next is locked until it [opens]; null when its source doesn't say. */
internal data class Lock(val opens: Instant?)

/** Where the user is in a series. With the next chapter locked there is nothing to go on with, whatever is open behind it. */
internal data class Place(
    /** The chapter that says where they are: the last one really read. Null when nothing was. */
    val anchor: Chapter? = null,
    /** The chapter to go on with, from [anchor] on. Null at the end of the series, before its start, or at a [lock]. */
    val next: Chapter? = null,
    /** The unread chapters from [next] on, or from [first] on when nothing was read, in reading order: up to a locked one. */
    val ahead: List<Chapter> = emptyList(),
    /** With Downloaded only on, the downloaded ones of [ahead], or of all without a [next]; null with it off. */
    val downloaded: List<Chapter>? = null,
    /** The chapter to start the series with, whatever was read. */
    val first: Chapter? = null,
    /** Why there is nothing [ahead] though the series goes on. */
    val lock: Lock? = null,
) {
    /** The chapter reading goes on with, or starts with. Null at the end of the series. */
    val goesOn: Chapter? get() = next ?: first.takeIf { anchor == null }

    /** The chapter Continue opens: [next], or the first downloaded one from there on when only those may be read. */
    val target: Chapter? get() = next?.let { downloaded?.firstOrNull() ?: it }

    /** Whether only downloaded chapters may be read and there is none to go on with. */
    val isMissing: Boolean get() = downloaded?.isEmpty() == true

    companion object {
        /** The place in a series read [through] these chapters; [downloaded] are the ids of those that may be read, null for all. */
        fun of(through: ReadThrough, downloaded: Set<Long>? = null): Place {
            val anchor = anchor(through) ?: return with(through) {
                val first = firstFree(shown, now, held)
                val ahead = first?.let(locks::openFrom).orEmpty()
                Place(
                    first = first,
                    ahead = ahead,
                    downloaded = downloaded?.let { shown.among(it) },
                    lock = first?.takeIf { ahead.isEmpty() }?.let(::lockOf),
                )
            }
            return at(anchor, through, downloaded)
        }

        /** The place of someone who read [anchor] last. */
        fun at(anchor: Chapter, through: ReadThrough, downloaded: Set<Long>? = null): Place = with(through) {
            val unread = ContinueChapter.of(shown, all, anchor.id, anchor.chapterNumber)
            val ahead = unread?.let(locks::openFrom).orEmpty()
            val next = ahead.firstOrNull()
            val readable = if (next == null) shown else locks.upToLock(unread!!).filter { !it.read }
            Place(
                anchor = anchor,
                next = next,
                ahead = ahead,
                downloaded = downloaded?.let { readable.among(it) },
                first = firstFree(shown, now, held),
                lock = if (unread != null && next == null) lockOf(unread) else null,
            )
        }

        private fun List<Chapter>.among(ids: Set<Long>) = filter { it.id in ids }.distinctBy(::numberOrId)

        /**
         * The chapter that says where the user is; null when nothing was read.
         *
         * A chapter only opened isn't it: one that isn't finished counts when a page was turned or its strip
         * scrolled. Where that isn't known (read before Home was here, or restored from a backup) it counts with
         * progress and [MIN_READING] of reading: a strip has progress as soon as it opens. Nor does peeking: an
         * unfinished chapter counts only with fewer than [PEEK] unread ones between the last finished one and it.
         * Looking back into a finished chapter keeps a chapter left halfway further on.
         */
        private fun anchor(through: ReadThrough): Chapter? {
            val shown = through.shown
            val position = shown.withIndex().associate { (index, chapter) -> chapter.id to index }
            val opened = through.opened
            val finished = opened.firstOrNull { (_, chapter) -> chapter.read }?.second ?: shown.lastOrNull { it.read }

            fun isPeek(chapter: Chapter): Boolean {
                val from = finished?.let { position[it.id] } ?: return false
                val to = position[chapter.id] ?: return false
                if (to <= from) return false
                return shown.subList(from + 1, to).filter { !it.read }.distinctBy(::numberOrId).size >= PEEK
            }

            fun isReadIn(mark: ReadMark, chapter: Chapter): Boolean = mark.moved ||
                (
                    chapter.lastPageRead > 0 &&
                        (mark.duration == 0L || mark.duration >= MIN_READING.inWholeMilliseconds)
                    )

            val counted = opened
                .filter { (mark, chapter) -> chapter.read || (!isPeek(chapter) && isReadIn(mark, chapter)) }
                .map { it.second }
            val last = counted.firstOrNull() ?: finished ?: return null
            val lastPosition = position[last.id]
            val halfway = counted.firstOrNull { !it.read }
                ?.takeIf { last.read && lastPosition != null && (position[it.id] ?: -1) > lastPosition }
            return halfway ?: last
        }

        private const val PEEK = 3
    }
}

/**
 * What a chapter of the series usually takes, in milliseconds: the median of the last ones read to their end. A reader
 * left open or a chapter skipped through isn't one. Null while too few were read to tell.
 */
internal val ReadThrough.pace: Long?
    get() {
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
