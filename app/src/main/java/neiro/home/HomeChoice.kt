package neiro.home

import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.toLocalDateTime
import kotlinx.datetime.todayIn
import neiro.place.SeriesStand
import tachiyomi.domain.manga.model.ContentRating
import tachiyomi.domain.manga.model.Manga
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/** A series Home may show, with where the user is in it. */
data class HomeCandidate(
    val manga: Manga,
    /** When it was last read, in epoch milliseconds; null without History. */
    val lastRead: Long?,
    val stand: SeriesStand,
) {
    /** Whether there is a chapter to go on with. */
    val goesOn: Boolean get() = stand.kind == SeriesStand.Kind.MIDDLE

    /** Whether the user had it open and left it on its first page. */
    val isOpened: Boolean
        get() = lastRead != null && stand.kind == SeriesStand.Kind.NOT_STARTED &&
            stand.nothing != SeriesStand.Why.LOCKED
}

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

    /**
     * When [candidate] was last read or got a new chapter since, whichever is later, if it is one the user is in; null
     * when it isn't.
     */
    fun inSince(candidate: HomeCandidate, now: Long): Long? = news(candidate, now)?.last?.toEpochMilliseconds()
        ?: candidate.lastRead?.takeIf { isLeft(candidate, it, now) }

    /**
     * Whether something was left to read when the user stopped, at [lastRead]: chapters that came later are new ones.
     * Series outside the library count once the user has begun them.
     */
    private fun isLeft(candidate: HomeCandidate, lastRead: Long, now: Long): Boolean {
        if (lastRead < now - STOPPED.inWholeMilliseconds) return false
        if (!candidate.manga.favorite && !candidate.stand.hasBegun) return false
        return candidate.stand.wasLeft(Instant.fromEpochMilliseconds(lastRead))
    }

    /** What came since [candidate] was last read, to a library series that was nearly caught up; null for nothing. */
    fun news(candidate: HomeCandidate, now: Long): SeriesStand.News? {
        val added = candidate.manga.favoriteAt?.toEpochMilliseconds() ?: return null
        val lastRead = candidate.lastRead ?: return null
        if (lastRead < following(now)) return null
        val since = maxOf(added, lastRead, now - STOPPED.inWholeMilliseconds)
        return candidate.stand.newSince(Instant.fromEpochMilliseconds(since)).takeIf {
            it.count > 0 &&
                it.older <= BEHIND
        }
    }

    /** When a chapter is expected soon: today and the days after it, in epoch days. */
    fun soon(now: Long, zone: TimeZone = TimeZoneContext.System.currentTimeZone()): LongRange {
        val today = Instant.fromEpochMilliseconds(now).toLocalDateTime(zone).date.toEpochDays()
        return today..<today + SOON
    }

    /** Whether [candidate] is read to its end, not long ago, and its next chapter is expected [soon]. */
    fun isWaiting(candidate: HomeCandidate, now: Long, soon: LongRange): Boolean = candidate.manga.favorite &&
        candidate.stand.isReadToEnd &&
        (candidate.lastRead ?: 0) >= now - STOPPED.inWholeMilliseconds &&
        candidate.stand.expected?.toEpochDays()?.let { it in soon } == true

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
        candidate.goesOn &&
        candidate.stand.hasBegun &&
        (candidate.lastRead == null || candidate.lastRead < now - STOPPED.inWholeMilliseconds)

    /** The day it is here, counted from 1970. */
    fun today(): Long = Clock.System.todayIn(TimeZoneContext.System.currentTimeZone()).toEpochDays()

    /** The place of the series [mangaId] among those that wait: another on each [day], whatever the others are. */
    fun turn(mangaId: Long, day: Long): Int = Random(mangaId * 31 + day).nextInt()

    /** Whether [manga] is for adults: from a source marked 18+ ([adultSources]), rated so, or by a genre. */
    fun isAdult(manga: Manga, adultSources: Set<Long>): Boolean = manga.source in adultSources ||
        manga.contentRating == ContentRating.Adults ||
        manga.genre.orEmpty().any { it.trim().lowercase() in ADULT_GENRES }

    private val ADULT_GENRES = setOf(
        "18+", "+18", "r18", "r-18", "r18+", "r-18+", "nsfw", "adult", "adults", "adults only", "adult content",
        "hentai", "smut", "erotica", "erotic", "pornographic", "porn", "pornhwa", "doujinshi hentai",
        "adulto", "adulte", "adultos", "erótico", "erotico", "érotique", "erwachsene", "yetişkin", "dewasa",
        "для взрослых", "эротика", "хентай", "成人", "18禁", "エロ", "성인", "người lớn",
    )
}
