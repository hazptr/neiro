package neiro.home

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import kotlinx.datetime.todayIn
import neiro.library.ContinueChapter
import neiro.live.firstFree
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.ContentRating
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaStatus
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * A chapter in History: when it was last open and for how long in all (0 when unknown), in milliseconds. [moved] when a
 * page of it is known to have been turned, or its strip scrolled.
 */
data class ReadMark(val chapterId: Long, val at: Long, val duration: Long, val moved: Boolean = false)

/** Where the user is in a series. */
data class Place(
    /** The chapter that says where they are: the last one really read. Null when nothing was. */
    val anchor: Chapter? = null,
    /** The chapter to go on with, from [anchor] on. Null at the end of the series, or before its start. */
    val next: Chapter? = null,
    /** The unread chapters from [next] on, or from [first] on when nothing was read, in reading order. */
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
) {
    /** The chapter reading goes on with, or starts with. Null at the end of the series. */
    val goesOn: Chapter? get() = next ?: first.takeIf { anchor == null }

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
         * History [marks], newest first.
         *
         * A chapter only opened doesn't move it: one that isn't finished counts when a page was turned or its strip
         * scrolled. Where that isn't known (read before Home was here, or restored from a backup) it counts with
         * progress and [MIN_READING] of reading: a strip has progress as soon as it opens. Nor does peeking: an unfinished chapter counts only with fewer than [PEEK] unread ones
         * between the last finished one and it. Looking back into a finished chapter keeps a chapter left halfway
         * further on.
         */
        fun of(shown: List<Chapter>, all: List<Chapter>, marks: List<ReadMark>): Place {
            val first = firstFree(shown, Clock.System.now())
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
                ?: return Place(first = first, ahead = first?.let { unreadFrom(shown, it) }.orEmpty(), shown = shown)
            val lastPosition = position[last.id]
            val halfway = counted.firstOrNull { !it.read }
                ?.takeIf { last.read && lastPosition != null && (position[it.id] ?: -1) > lastPosition }
            val anchor = halfway ?: last

            val next = ContinueChapter.of(shown, all, anchor.id, anchor.chapterNumber)
            val ahead = next?.let { unreadFrom(shown, it) }.orEmpty()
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

        private fun unreadFrom(shown: List<Chapter>, from: Chapter): List<Chapter> =
            shown.dropWhile { it.id != from.id }.filter { !it.read }.distinctBy(::numberOrId)

        /** Uploads of a chapter count once. */
        private fun numberOrId(chapter: Chapter): Any =
            if (chapter.isRecognizedNumber) chapter.chapterNumber else "id ${chapter.id}"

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

/** A series Home may show, with where the user is in it. */
data class HomeCandidate(
    val manga: Manga,
    /** When it was last read, in epoch milliseconds; null without History. */
    val lastRead: Long?,
    val place: Place,
)

/** How long ago a series was last read: [count] of [unit]. */
data class Away(val count: Int, val unit: Unit) {
    enum class Unit { WEEKS, MONTHS, YEARS }
}

/** Which series Home shows, and where. Times are in epoch milliseconds. */
object HomeChoice {

    /** Series in a row of Home. */
    const val ROW_MAX = 12

    /** Read within this: in the middle of it. Longer ago: stopped. */
    val STOPPED = 45.days

    /** Read within this: following it. */
    private val FOLLOWING = 60.days

    /** Unread chapters older than the new ones a followed series may have. */
    private const val BEHIND = 3

    /** Not read for this long: a break. */
    private val BREAK = 14.days

    /** Caught-up series after the ones to go on with. */
    const val WAITING_MAX = 3

    /** Days from today on that a chapter is expected soon in. */
    private const val SOON = 7

    /** The states no next chapter is waited for in. */
    val ENDED = setOf(
        MangaStatus.Completed,
        MangaStatus.PublishingFinished,
        MangaStatus.Cancelled,
        MangaStatus.OnHiatus,
        MangaStatus.Dropped,
    )

    /** Read chapters that make a series one the user started, not one they tried. */
    const val STARTED = 3

    /**
     * When [candidate] was last read or got a new chapter since, whichever is later, if it is one the user is in; null
     * when it isn't.
     */
    fun inSince(candidate: HomeCandidate, now: Long): Long? =
        newChapters(candidate, now).maxOfOrNull { it.dateFetch.toEpochMilliseconds() }
            ?: candidate.lastRead?.takeIf { isLeft(candidate, it, now) }

    /**
     * Whether something was left to read when the user stopped, at [lastRead]: chapters that came later are new ones.
     * Series outside the library count once a few chapters are read.
     */
    private fun isLeft(candidate: HomeCandidate, lastRead: Long, now: Long): Boolean {
        val next = candidate.place.next ?: return false
        if (lastRead < now - STOPPED.inWholeMilliseconds) return false
        if (!candidate.manga.favorite && candidate.place.readCount < STARTED) return false
        return candidate.place.halfway || next.dateFetch.toEpochMilliseconds() <= lastRead
    }

    /** The chapters that came since [candidate] was last read, to a library series that was nearly caught up. */
    fun newChapters(candidate: HomeCandidate, now: Long): List<Chapter> {
        val added = candidate.manga.favoriteAt?.toEpochMilliseconds() ?: return emptyList()
        val lastRead = candidate.lastRead ?: return emptyList()
        if (candidate.place.next == null || lastRead < following(now)) return emptyList()
        val since = maxOf(added, lastRead, now - STOPPED.inWholeMilliseconds)
        val (fresh, older) = candidate.place.ahead.partition { it.dateFetch.toEpochMilliseconds() > since }
        return if (older.size > BEHIND) emptyList() else fresh
    }

    /** When a chapter is expected soon: today and the days after it, in epoch milliseconds. */
    fun soon(now: Long, zone: TimeZone = TimeZone.currentSystemDefault()): LongRange {
        val today = Instant.fromEpochMilliseconds(now).toLocalDateTime(zone).date
        val end = LocalDate.fromEpochDays(today.toEpochDays() + SOON)
        return today.atStartOfDayIn(zone).toEpochMilliseconds()..<end.atStartOfDayIn(zone).toEpochMilliseconds()
    }

    /** Whether [candidate] is read to its end, not long ago, and its next chapter is expected [soon]. */
    fun isWaiting(candidate: HomeCandidate, now: Long, soon: LongRange): Boolean =
        candidate.manga.favorite &&
            candidate.manga.status !in ENDED &&
            candidate.place.next == null &&
            candidate.place.anchor != null &&
            (candidate.lastRead ?: 0) >= now - STOPPED.inWholeMilliseconds &&
            candidate.manga.expectedNextUpdate?.toEpochMilliseconds()?.let { it in soon } == true

    /**
     * The minutes the chapter to go on with still takes at the [Place.pace], [share] of it read. Null when that can't be
     * told, also of a chapter left halfway without a known share.
     */
    fun minutes(place: Place, share: Double?): Int? {
        val pace = place.pace ?: return null
        if (place.next == null || (share == null && place.halfway)) return null
        return (pace * (1 - (share ?: 0.0)) / 1.minutes.inWholeMilliseconds).roundToInt().coerceAtLeast(1)
    }

    /** How long ago [lastRead] was, once that is a break. */
    fun away(lastRead: Long?, now: Long): Away? {
        val since = ((now - (lastRead ?: return null)) / 1.days.inWholeMilliseconds).toInt()
        return when {
            since < BREAK.inWholeDays -> null
            since < 9 * 7 -> Away(since / 7, Away.Unit.WEEKS)
            since < 365 -> Away((since / 30).coerceAtMost(11), Away.Unit.MONTHS)
            else -> Away(since / 365, Away.Unit.YEARS)
        }
    }

    /**
     * Whether Home goes back to its first series: the one shown, at [page] of the series [before], was read to its end
     * since, and there is one to go on with.
     */
    fun startsOver(before: List<HomeSeries>, page: Int, now: List<HomeSeries>): Boolean {
        val shown = before.getOrNull(page)?.takeUnless { it.isUpToDate } ?: return false
        return now.any { it.mangaId == shown.mangaId && it.isUpToDate } && !now.first().isUpToDate
    }

    /** New chapters of a series count when it was read after this. */
    fun following(now: Long): Long = now - FOLLOWING.inWholeMilliseconds

    /** Whether [candidate] is one to go on with: a started library series not read for a while, with more to read. */
    fun isStopped(candidate: HomeCandidate, now: Long): Boolean =
        candidate.manga.favorite &&
            candidate.place.next != null &&
            candidate.place.readCount >= STARTED &&
            (candidate.lastRead == null || candidate.lastRead < now - STOPPED.inWholeMilliseconds)

    /** The day it is here, counted from 1970. */
    fun today(): Long = Clock.System.todayIn(TimeZone.currentSystemDefault()).toEpochDays()

    /** The place of the series [mangaId] among those that wait: another on each [day], whatever the others are. */
    fun turn(mangaId: Long, day: Long): Int = Random(mangaId * 31 + day).nextInt()

    /** Whether [manga] is for adults: from a source marked 18+ ([adultSources]), rated so, or by a genre. */
    fun isAdult(manga: Manga, adultSources: Set<Long>): Boolean =
        manga.source in adultSources ||
            manga.contentRating == ContentRating.Adults ||
            manga.genre.orEmpty().any { it.trim().lowercase() in ADULT_GENRES }

    /** The states that go first among the stopped ones: nothing more to wait for. */
    val FINISHED = setOf(MangaStatus.Completed, MangaStatus.PublishingFinished)

    private val ADULT_GENRES = setOf(
        "18+", "+18", "r18", "r-18", "r18+", "r-18+", "nsfw", "adult", "adults", "adults only", "adult content",
        "hentai", "smut", "erotica", "erotic", "pornographic", "porn", "pornhwa", "doujinshi hentai",
        "adulto", "adulte", "adultos", "erótico", "erotico", "érotique", "erwachsene", "yetişkin", "dewasa",
        "для взрослых", "эротика", "хентай", "成人", "18禁", "エロ", "성인", "người lớn",
    )
}
