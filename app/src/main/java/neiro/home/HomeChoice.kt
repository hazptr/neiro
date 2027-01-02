package neiro.home

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.toLocalDateTime
import kotlinx.datetime.todayIn
import neiro.place.Place
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.ContentRating
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaStatus
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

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

/** The day its next chapter is expected, of a series that goes on. */
val Manga.nextChapter: LocalDate?
    get() = nextUpdate?.takeIf { status in HomeChoice.GOING_ON }

/** The day there is more to read of a series that is up to date: when the next chapter [opens], else [nextChapter]. */
fun Manga.nextToRead(opens: Instant?): LocalDate? =
    opens?.toLocalDateTime(TimeZoneContext.System.currentTimeZone())?.date ?: nextChapter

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

    /** The states a next chapter is waited for in. Many sources don't name one. */
    val GOING_ON = setOf(MangaStatus.Ongoing, MangaStatus.Unknown)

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

    /** When a chapter is expected soon: today and the days after it, in epoch days. */
    fun soon(now: Long, zone: TimeZone = TimeZoneContext.System.currentTimeZone()): LongRange {
        val today = Instant.fromEpochMilliseconds(now).toLocalDateTime(zone).date.toEpochDays()
        return today..<today + SOON
    }

    /** Whether [candidate] is read to its end, not long ago, and its next chapter is expected [soon]. */
    fun isWaiting(candidate: HomeCandidate, now: Long, soon: LongRange): Boolean = candidate.manga.favorite &&
        candidate.place.next == null &&
        candidate.place.anchor != null &&
        (candidate.lastRead ?: 0) >= now - STOPPED.inWholeMilliseconds &&
        candidate.manga.nextToRead(candidate.place.lock?.opens)?.toEpochDays()?.let { it in soon } == true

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
    fun isStopped(candidate: HomeCandidate, now: Long): Boolean = candidate.manga.favorite &&
        candidate.place.next != null &&
        candidate.place.readCount >= STARTED &&
        (candidate.lastRead == null || candidate.lastRead < now - STOPPED.inWholeMilliseconds)

    /** The day it is here, counted from 1970. */
    fun today(): Long = Clock.System.todayIn(TimeZoneContext.System.currentTimeZone()).toEpochDays()

    /** The place of the series [mangaId] among those that wait: another on each [day], whatever the others are. */
    fun turn(mangaId: Long, day: Long): Int = Random(mangaId * 31 + day).nextInt()

    /** Whether [manga] is for adults: from a source marked 18+ ([adultSources]), rated so, or by a genre. */
    fun isAdult(manga: Manga, adultSources: Set<Long>): Boolean = manga.source in adultSources ||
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
