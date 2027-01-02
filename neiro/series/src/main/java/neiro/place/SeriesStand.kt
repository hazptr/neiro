package neiro.place

import androidx.compose.runtime.Immutable
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import neiro.chapters.chapterNumber
import neiro.chapters.isRecognizedNumber
import neiro.live.isSold
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ContentAccess
import tachiyomi.domain.manga.model.MangaStatus
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** Where the user is in a series. Whoever shows a series asks this, and never works it out of its chapters. */
@Immutable
data class SeriesStand(
    val kind: Kind,
    /** The one its button and its picture are of: to go on or to start with, else the last one read. Null when [Kind.EMPTY]. */
    val chapter: Chapter? = null,
    /** The page it is at there, by index; [LAST] for the last one. */
    val page: Int = 0,
    /** Where the series begins, for reading it again. */
    val first: Chapter? = null,
    /** Why there is nothing to read, if there isn't. */
    val nothing: Why? = null,
    /** The day there is more to read of one that is [Kind.UP_TO_DATE]: the next chapter opens, or its source usually has it. */
    val expected: LocalDate? = null,
    /** How many chapters there are to read from here on. */
    val left: Int = 0,
    /** The number of the last chapter read, when it has one. */
    val lastNumber: Double? = null,
    /** Whether enough was read for a series the user started, not one they tried. */
    val hasBegun: Boolean = false,
    /** Whether the pages of [chapter] may not load because its source sells it, though the user had it open. */
    val isSold: Boolean = false,
    /** When this says something else though nothing was written. */
    val changesAt: Instant? = null,
    /** The chapter that comes next, downloaded or not. */
    private val nextId: Long? = null,
    /** When the chapter that comes next was there first, locked or not. */
    private val nextCame: Instant? = null,
    /** When each chapter that is left could be read first. */
    private val arrivals: List<Instant> = emptyList(),
    /** What a chapter takes, in milliseconds. */
    private val pace: Long? = null,
) {
    enum class Kind { NOT_STARTED, MIDDLE, UP_TO_DATE, FINISHED, EMPTY }

    enum class Why {
        /** All of it is read. */
        READ,

        /** The next chapter is locked. */
        LOCKED,

        /** Only downloaded chapters may be read, and there is none. */
        NOT_DOWNLOADED,
    }

    /** Chapters that came after a moment: how many, when the [last] one did, and how many [older] ones are unread too. */
    data class News(val count: Int, val older: Int, val last: Instant?)

    /** The chapter reading goes on or starts with. */
    val goesOn: Chapter?
        get() = chapter.takeIf { nothing == null && (kind == Kind.MIDDLE || kind == Kind.NOT_STARTED) }

    /** The one its button opens: the series' beginning, to read a finished one again. */
    val opens: Chapter? get() = first.takeIf { kind == Kind.FINISHED } ?: chapter

    val isMissing: Boolean get() = nothing == Why.NOT_DOWNLOADED

    /** Whether nothing comes after the last chapter read, as far as anybody knows. */
    val isReadToEnd: Boolean get() = (kind == Kind.UP_TO_DATE || kind == Kind.FINISHED) && nothing != Why.LOCKED

    /** What of a series begun can be read now and couldn't at the moment [at]: a chapter that opened since is new too. */
    fun newSince(at: Instant): News {
        val fresh = arrivals.filter { it > at }
        return News(fresh.size, older = arrivals.size - fresh.size, last = fresh.maxOrNull())
    }

    /** Whether the next chapter was there at the moment [at], though it may have been locked then. */
    fun wasLeft(at: Instant): Boolean = kind == Kind.MIDDLE && (page > 0 || nextCame?.let { it <= at } == true)

    /**
     * The minutes [chapter] still takes, [share] of it read. Null when that can't be told, also of one left halfway
     * without a known share.
     */
    fun minutes(share: Double?): Int? {
        if (pace == null || kind != Kind.MIDDLE || (share == null && page > 0)) return null
        return (pace * (1 - (share ?: 0.0)) / 1.minutes.inWholeMilliseconds).roundToInt().coerceAtLeast(1)
    }

    /** Whether a picture of the chapter [chapterId] shows this place. */
    fun isAt(chapterId: Long): Boolean = kind == Kind.MIDDLE && (chapterId == nextId || chapterId == chapter?.id)

    companion object {
        const val LAST = Int.MAX_VALUE

        /** Read chapters that make a series one the user has begun. */
        const val BEGUN = 3

        /** Where the user is by [facts] as they are at [now]. */
        fun of(facts: StandFacts, now: Instant, zone: TimeZone): SeriesStand {
            val through = ReadThrough.of(facts, now)
            val place = facts.place(through)
            val stand = of(place, facts.manga.status)
            return stand.copy(
                expected = (place.lock?.opens?.toLocalDateTime(zone)?.date ?: facts.manga.nextChapter)
                    .takeIf { stand.kind == Kind.UP_TO_DATE },
                hasBegun = facts.all.filter { it.read }.distinctBy(::numberOrId).size >= BEGUN,
                isSold = stand.chapter?.isSold(now) == true,
                changesAt = facts.nextOpening(now),
                nextCame = place.next?.let(through.uploads)?.minOf { it.dateFetch },
                arrivals = if (place.next == null) emptyList() else arrivals(place.ahead, through.uploads, now),
                pace = through.pace,
            )
        }

        internal fun of(place: Place, status: MangaStatus): SeriesStand {
            val next = place.target
            val anchor = place.anchor
            val start = place.downloaded?.firstOrNull() ?: place.first
            val stand = when {
                next != null -> SeriesStand(
                    kind = Kind.MIDDLE,
                    chapter = next,
                    page = if (next.read) 0 else next.lastPageRead,
                    nothing = Why.NOT_DOWNLOADED.takeIf { place.isMissing },
                    nextId = place.next?.id,
                )

                // With every chapter hidden there is nowhere to stand
                anchor != null && place.first != null -> {
                    val isFinished = status.isOver && place.lock == null
                    SeriesStand(
                        kind = if (isFinished) Kind.FINISHED else Kind.UP_TO_DATE,
                        chapter = anchor,
                        page = LAST,
                        nothing = when {
                            place.lock != null -> Why.LOCKED
                            isFinished && place.isMissing -> Why.NOT_DOWNLOADED
                            else -> Why.READ
                        },
                    )
                }

                start != null -> SeriesStand(
                    kind = Kind.NOT_STARTED,
                    chapter = start,
                    page = start.lastPageRead,
                    nothing = when {
                        place.isMissing -> Why.NOT_DOWNLOADED
                        place.lock != null && place.downloaded == null -> Why.LOCKED
                        else -> null
                    },
                )

                else -> SeriesStand(Kind.EMPTY)
            }
            return stand.copy(
                first = if (stand.kind == Kind.MIDDLE) place.first else start.takeIf { stand.kind != Kind.EMPTY },
                left = (place.downloaded ?: place.ahead).size.takeIf { next != null || anchor == null } ?: 0,
                lastNumber = anchor?.takeIf { it.isRecognizedNumber }?.chapterNumber,
            )
        }

        /**
         * Where a series likely stands by the library's counts, for the few frames until that is known: [read] of its
         * [total] chapters, and whether it [wasOpen].
         */
        fun guess(read: Int, total: Int, wasOpen: Boolean, status: MangaStatus): Kind = when {
            total == 0 -> Kind.EMPTY
            read == 0 && !wasOpen -> Kind.NOT_STARTED
            read < total -> Kind.MIDDLE
            status.isOver -> Kind.FINISHED
            else -> Kind.UP_TO_DATE
        }

        /**
         * When each of [ahead] could be read here first: once the first of its [uploads] was there and open, and those
         * before it that were locked had opened.
         */
        private fun arrivals(ahead: List<Chapter>, uploads: (Chapter) -> List<Chapter>, now: Instant): List<Instant> {
            fun opened(upload: Chapter) =
                (upload.contentAccess as? ContentAccess.Scheduled)?.unlockAt?.takeIf { it <= now }
                    ?: Instant.DISTANT_PAST

            var allOpened = Instant.DISTANT_PAST
            return ahead.map { chapter ->
                val first = uploads(chapter).filter { it.id == chapter.id || !it.isSold(now) }
                    .minBy { maxOf(it.dateFetch, opened(it)) }
                allOpened = maxOf(allOpened, opened(first))
                maxOf(first.dateFetch, allOpened)
            }
        }
    }
}
