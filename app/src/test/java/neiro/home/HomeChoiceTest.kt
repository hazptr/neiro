package neiro.home

import io.kotest.matchers.shouldBe
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import mihon.core.common.MangaOrdinal
import neiro.library.SeriesKey
import neiro.place.Place
import neiro.place.ReadMark
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.ContentRating
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaStatus
import tachiyomi.domain.manga.model.asMangaCover
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

class HomeChoiceTest {

    private val now = 1_000.days.inWholeMilliseconds
    private fun ago(days: Int) = now - days.days.inWholeMilliseconds

    /** Chapters 1 to [count] by id and number, the first [read] of them read, fetched [fetched] days ago. */
    private fun chapters(count: Int, read: Int, fetched: Int = 100, change: (Chapter) -> Chapter = { it }) =
        (1..count).map {
            change(
                Chapter.create().copy(
                    id = it.toLong(),
                    number = MangaOrdinal.parse(it.toString()),
                    read = it <= read,
                    dateFetch = Instant.fromEpochMilliseconds(ago(fetched)),
                ),
            )
        }

    private fun List<Chapter>.at(id: Long, page: Int) = map { if (it.id == id) it.copy(lastPageRead = page) else it }

    private fun mark(id: Long, seconds: Int = 60, moved: Boolean = false) = ReadMark(id, now, seconds * 1000L, moved)

    private fun place(chapters: List<Chapter>, vararg marks: ReadMark) =
        Place.of(chapters, chapters, marks.toList(), Instant.fromEpochMilliseconds(now), held = emptySet())

    private fun candidate(place: Place, lastRead: Int? = 1, favorite: Boolean = true) = HomeCandidate(
        manga = Manga.create().copy(favoriteAt = Instant.fromEpochMilliseconds(ago(500)).takeIf { favorite }),
        lastRead = lastRead?.let(::ago),
        place = place,
    )

    @Test
    fun `an unfinished chapter goes on, a finished one gives the next`() {
        val chapters = chapters(5, read = 2)
        place(chapters.at(3, 4), mark(3), mark(2)).next?.id shouldBe 3
        place(chapters, mark(2)).next?.id shouldBe 3
    }

    @Test
    fun `a chapter only opened doesn't move the place`() {
        // Chapter 2 is left unread behind the user, and opened for a look
        val chapters = chapters(6, read = 4) { if (it.id == 2L) it.copy(read = false) else it }
        place(chapters, mark(2, seconds = 300), mark(4)).next?.id shouldBe 5
        place(chapters.at(2, 1), mark(2, seconds = 3), mark(4)).next?.id shouldBe 5
    }

    @Test
    fun `a page turned counts however short it was`() {
        val chapters = chapters(6, read = 4) { if (it.id == 2L) it.copy(read = false) else it }
        place(chapters, mark(2, seconds = 1, moved = true), mark(4)).next?.id shouldBe 2
        // A series tried for a second
        place(chapters(5, read = 0), mark(1, seconds = 1, moved = true)).next?.id shouldBe 1
        place(chapters(5, read = 0), mark(1, seconds = 1)).next shouldBe null
    }

    @Test
    fun `without a known movement, progress and time decide, and an unknown time counts`() {
        val chapters = chapters(5, read = 0).at(1, 3)
        place(chapters, mark(1, seconds = 20)).next?.id shouldBe 1
        place(chapters, mark(1, seconds = 0)).next?.id shouldBe 1
        place(chapters, mark(1, seconds = 5)).next shouldBe null
    }

    @Test
    fun `what comes next starts at the place, not at chapters skipped before it`() {
        // Started at chapter 5, stopped in 6
        val chapters = chapters(9, read = 0) { if (it.id == 5L) it.copy(read = true) else it }.at(6, 3)
        place(chapters, mark(6), mark(5)).ahead.map { it.id } shouldBe listOf(6L, 7L, 8L, 9L)
        place(chapters.at(6, 0), mark(5)).ahead.map { it.id } shouldBe listOf(6L, 7L, 8L, 9L)
        // A read one further on isn't next
        val gap = chapters(9, read = 4) { if (it.id == 7L) it.copy(read = true) else it }
        place(gap, mark(4)).ahead.map { it.id } shouldBe listOf(5L, 6L, 8L, 9L)
    }

    @Test
    fun `a series not started has all of it before it, and isn't new for it`() {
        val place = place(chapters(4, read = 0, fetched = 0))
        place.next shouldBe null
        place.ahead.map { it.id } shouldBe listOf(1L, 2L, 3L, 4L)
        HomeChoice.newChapters(candidate(place, lastRead = 1), now) shouldBe emptyList()
    }

    @Test
    fun `nothing comes after the end, whatever was skipped`() {
        val chapters = chapters(5, read = 5) { if (it.id == 2L) it.copy(read = false) else it }
        place(chapters, mark(5)).ahead shouldBe emptyList()
    }

    @Test
    fun `peeking far ahead doesn't move the place`() {
        val chapters = chapters(20, read = 3)
        place(chapters.at(15, 4), mark(15, moved = true), mark(3)).next?.id shouldBe 4
        place(chapters.at(5, 4), mark(5, moved = true), mark(3)).next?.id shouldBe 5
    }

    @Test
    fun `looking back into a finished chapter keeps the one left halfway`() {
        val chapters = chapters(6, read = 3).at(4, 7)
        place(chapters, mark(1), mark(4), mark(3)).next?.id shouldBe 4
    }

    @Test
    fun `a series read to its end has nothing to go on with`() {
        place(chapters(3, read = 3), mark(3)).next shouldBe null
        place(chapters(3, read = 0)).next shouldBe null
    }

    @Test
    fun `near the place are a few chapters before it and more after it`() {
        place(chapters(20, read = 9), mark(9)).near().map { it.id } shouldBe (7L..16L).toList()
        place(chapters(20, read = 0)).near().map { it.id } shouldBe (1L..7L).toList()
        place(chapters(20, read = 20), mark(20)).near().map { it.id } shouldBe (17L..20L).toList()
        place(emptyList()).near() shouldBe emptyList()
    }

    @Test
    fun `uploads of a chapter near the place count once and all stand there`() {
        // Two uploads of each chapter
        val chapters = chapters(20, read = 0) { it.copy(number = MangaOrdinal("${(it.id + 1) / 2}")) }
        place(chapters).near().map { it.id } shouldBe (1L..14L).toList()
    }

    @Test
    fun `reading goes on at the place, starts at the first and ends with the last`() {
        place(chapters(5, read = 2), mark(2)).goesOn?.id shouldBe 3
        place(chapters(5, read = 0)).goesOn?.id shouldBe 1
        place(chapters(5, read = 5), mark(5)).goesOn shouldBe null
    }

    @Test
    fun `a picture shows only the chapter to go on with`() {
        val finished = place(chapters(5, read = 2), mark(2))
        finished.isAt(3) shouldBe true
        finished.isAt(2) shouldBe false
        place(chapters(2, read = 2), mark(2)).isAt(2) shouldBe false
    }

    @Test
    fun `in the middle of a series until 45 days after`() {
        val waiting = place(chapters(10, read = 5), mark(5))
        HomeChoice.inSince(candidate(waiting, lastRead = 44), now) shouldBe ago(44)
        HomeChoice.inSince(candidate(waiting, lastRead = 46), now) shouldBe null
        HomeChoice.inSince(candidate(waiting, lastRead = null), now) shouldBe null
        HomeChoice.inSince(candidate(place(chapters(5, read = 5), mark(5))), now) shouldBe null
    }

    @Test
    fun `a new chapter brings a series back up`() {
        val caughtUp = place(chapters(10, read = 9, fetched = 1), mark(9))
        HomeChoice.inSince(candidate(caughtUp, lastRead = 5), now) shouldBe ago(1)
        HomeChoice.inSince(candidate(caughtUp, lastRead = 59), now) shouldBe ago(1)
        // It was there when the series was last read
        val left = place(chapters(10, read = 9, fetched = 7), mark(9))
        HomeChoice.newChapters(candidate(left, lastRead = 5), now) shouldBe emptyList()
        HomeChoice.inSince(candidate(left, lastRead = 5), now) shouldBe ago(5)
    }

    @Test
    fun `a series outside the library counts once started`() {
        val tried = candidate(place(chapters(10, read = 1), mark(1)), favorite = false)
        HomeChoice.inSince(tried, now) shouldBe null
        val started = candidate(place(chapters(10, read = 4), mark(4)), favorite = false)
        HomeChoice.inSince(started, now) shouldBe ago(1)
    }

    @Test
    fun `new chapters are for followed series that are nearly caught up`() {
        val fresh = place(chapters(10, read = 9, fetched = 2), mark(9))
        HomeChoice.newChapters(candidate(fresh, lastRead = 20), now).map { it.id } shouldBe listOf(10L)
        HomeChoice.newChapters(candidate(fresh, lastRead = 90), now) shouldBe emptyList()
        HomeChoice.newChapters(candidate(fresh, lastRead = null), now) shouldBe emptyList()
        HomeChoice.newChapters(candidate(fresh, lastRead = 20, favorite = false), now) shouldBe emptyList()
        val old = place(chapters(10, read = 9, fetched = 46), mark(9))
        HomeChoice.newChapters(candidate(old, lastRead = 50), now) shouldBe emptyList()
        val behind = chapters(20, read = 9) {
            if (it.id == 20L) it.copy(dateFetch = Instant.fromEpochMilliseconds(ago(1))) else it
        }
        HomeChoice.newChapters(candidate(place(behind, mark(9)), lastRead = 5), now) shouldBe emptyList()
    }

    @Test
    fun `a new chapter counts once, however many uploads it has`() {
        val chapters = chapters(10, read = 7) {
            it.copy(dateFetch = Instant.fromEpochMilliseconds(ago(if (it.id > 8) 1 else 100)))
        }
        val copy = chapters.last().copy(id = 99)
        val place = place(chapters + copy, mark(7))
        HomeChoice.newChapters(candidate(place, lastRead = 5), now).map { it.id } shouldBe listOf(9L, 10L)
        place.ahead.size shouldBe 3
    }

    /** The pace after reading chapters for [seconds] each, all but the [unfinished] to their end. */
    private fun pace(vararg seconds: Int, unfinished: Set<Long> = emptySet()): Long? {
        val chapters = chapters(20, read = seconds.size) { if (it.id in unfinished) it.copy(read = false) else it }
        // Newest first
        val marks = seconds.indices.map { mark(seconds.size - it.toLong(), seconds[it]) }
        return place(chapters, *marks.toTypedArray()).pace?.div(1000)
    }

    @Test
    fun `the pace is the middle of the last chapters read to their end`() {
        pace(300, 360) shouldBe null
        pace(300, 360, 420) shouldBe 360
        pace(300, 360, 420, 480) shouldBe 390
        // One chapter took long
        pace(300, 3_000, 320) shouldBe 320
        // The chapters before the last nine don't count
        pace(*IntArray(9) { 100 }, 900, 900, 900, 900, 900, 900, 900, 900, 900, 900) shouldBe 100
    }

    @Test
    fun `skipping through, a reader left open and unfinished chapters give no pace`() {
        pace(5, 0, 300, 360) shouldBe null
        pace(5, 0, 300, 360, 420) shouldBe 360
        pace(20_000, 8_000, 300, 360) shouldBe null
        pace(300, 360, 420, unfinished = setOf(2)) shouldBe null
    }

    @Test
    fun `minutes are for the rest of the chapter`() {
        val chapters = chapters(5, read = 2)
        val place = place(chapters, mark(2)).copy(pace = 360_000)
        HomeChoice.minutes(place, share = null) shouldBe 6
        HomeChoice.minutes(place, share = 0.5) shouldBe 3
        HomeChoice.minutes(place, share = 0.99) shouldBe 1
        HomeChoice.minutes(place.copy(pace = null), share = null) shouldBe null
        val halfway = place(chapters.at(3, 4), mark(3)).copy(pace = 360_000)
        HomeChoice.minutes(halfway, share = null) shouldBe null
        HomeChoice.minutes(halfway, share = 0.25) shouldBe 5
        HomeChoice.minutes(place(chapters(3, read = 3), mark(3)).copy(pace = 360_000), share = null) shouldBe null
    }

    @Test
    fun `a break is two weeks or more`() {
        fun away(days: Int) = HomeChoice.away(ago(days), now)
        HomeChoice.away(null, now) shouldBe null
        away(13) shouldBe null
        away(14) shouldBe Away(2, Away.Unit.WEEKS)
        away(27) shouldBe Away(3, Away.Unit.WEEKS)
        away(62) shouldBe Away(8, Away.Unit.WEEKS)
        away(63) shouldBe Away(2, Away.Unit.MONTHS)
        away(364) shouldBe Away(11, Away.Unit.MONTHS)
        away(800) shouldBe Away(2, Away.Unit.YEARS)
    }

    @Test
    fun `a line gives up its end first`() {
        shorter(listOf("Chapter 11", "40%", "5 left", "about 6 min")) shouldBe listOf(
            "Chapter 11 · 40% · 5 left · about 6 min",
            "Chapter 11 · 40% · 5 left",
            "Chapter 11 · 40%",
            "Chapter 11",
        )
    }

    @Test
    fun `caught up waits when its next chapter is due within a week`() {
        val soon = HomeChoice.soon(now, TimeZone.UTC)
        fun waits(
            due: Int?,
            read: Int = 5,
            lastRead: Int = 3,
            status: MangaStatus = MangaStatus.Ongoing,
            favorite: Boolean = true,
        ): Boolean {
            val candidate = candidate(place(chapters(5, read), mark(read.toLong())), lastRead, favorite)
            val manga = candidate.manga.copy(
                status = status,
                nextUpdate = due?.let {
                    (Instant.fromEpochMilliseconds(now) + it.days).toLocalDateTime(TimeZone.UTC).date
                },
            )
            return HomeChoice.isWaiting(candidate.copy(manga = manga), now, soon)
        }
        waits(due = 0) shouldBe true
        waits(due = 6) shouldBe true
        waits(due = 6, status = MangaStatus.Unknown) shouldBe true
        waits(due = 7) shouldBe false
        waits(due = -1) shouldBe false
        waits(due = null) shouldBe false
        waits(due = 2, read = 4) shouldBe false
        waits(due = 2, lastRead = 46) shouldBe false
        waits(due = 2, favorite = false) shouldBe false
        (MangaStatus.entries - HomeChoice.GOING_ON).forEach { waits(due = 2, status = it) shouldBe false }
    }

    @Test
    fun `Home starts over when the series shown was read to its end`() {
        fun series(id: Long, isUpToDate: Boolean = false) = HomeSeries(
            id,
            SeriesKey(1, "/$id"),
            "",
            Manga.create().asMangaCover(),
            1,
            1.0,
            "",
            null,
            isUpToDate = isUpToDate,
        )
        val before = listOf(series(1), series(2), series(3, isUpToDate = true))
        val after = listOf(series(1), series(3, isUpToDate = true), series(2, isUpToDate = true))
        HomeChoice.startsOver(before, page = 1, now = after) shouldBe true
        // Still to read, or picked while it was up to date
        HomeChoice.startsOver(before, page = 0, now = after) shouldBe false
        HomeChoice.startsOver(before, page = 2, now = after) shouldBe false
        // Nothing to go on with
        HomeChoice.startsOver(before, page = 1, now = after.drop(1)) shouldBe false
        HomeChoice.startsOver(emptyList(), page = 0, now = after) shouldBe false
    }

    @Test
    fun `stopped ones are started library series not read for a while`() {
        val stopped = place(chapters(10, read = 5), mark(5))
        HomeChoice.isStopped(candidate(stopped, lastRead = 90), now) shouldBe true
        HomeChoice.isStopped(candidate(stopped, lastRead = null), now) shouldBe true
        HomeChoice.isStopped(candidate(stopped, lastRead = 10), now) shouldBe false
        HomeChoice.isStopped(candidate(stopped, lastRead = 90, favorite = false), now) shouldBe false
        HomeChoice.isStopped(candidate(place(chapters(10, read = 1), mark(1)), lastRead = 90), now) shouldBe false
        HomeChoice.isStopped(candidate(place(chapters(5, read = 5), mark(5)), lastRead = 90), now) shouldBe false
    }

    @Test
    fun `adult by source, rating or genre`() {
        val manga = Manga.create().copy(source = 7, genre = listOf("Romance", "Drama"))
        HomeChoice.isAdult(manga, emptySet()) shouldBe false
        HomeChoice.isAdult(manga, setOf(7)) shouldBe true
        HomeChoice.isAdult(manga.copy(contentRating = ContentRating.Adults), emptySet()) shouldBe true
        HomeChoice.isAdult(manga.copy(genre = listOf("Drama", " Smut ")), emptySet()) shouldBe true
        HomeChoice.isAdult(manga.copy(genre = null), emptySet()) shouldBe false
    }

    @Test
    fun `with Downloaded only on it goes to the next downloaded chapter from the place`() {
        val chapters = chapters(9, read = 3)
        val place = place(chapters, mark(3)).within(chapters, setOf(1L, 3L, 6L, 8L))
        place.target?.id shouldBe 6
        place.downloaded?.map { it.id } shouldBe listOf(6L, 8L)
        place.isMissing shouldBe false
        // Turned off again it is at the next one, whichever is read first
        place.next?.id shouldBe 4
        place.isAt(4) shouldBe true
        place.isAt(6) shouldBe true
    }

    @Test
    fun `with none downloaded ahead it says so, whatever is downloaded before the place`() {
        val chapters = chapters(9, read = 3) { if (it.id == 2L) it.copy(read = false) else it }
        val place = place(chapters, mark(3)).within(chapters, setOf(2L, 3L))
        place.isMissing shouldBe true
        place.target?.id shouldBe 4
        place.within(chapters, null).target?.id shouldBe 4
    }

    @Test
    fun `the upload that is downloaded stands for its chapter`() {
        val chapters = chapters(5, read = 3)
        val both = chapters.flatMap { listOf(it, it.copy(id = it.id + 10)) }
        place(both, mark(3)).within(both, setOf(14L)).downloaded?.map { it.id } shouldBe listOf(14L)
    }
}
