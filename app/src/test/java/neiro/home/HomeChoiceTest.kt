package neiro.home

import io.kotest.matchers.shouldBe
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import mihon.core.common.MangaOrdinal
import neiro.library.SeriesKey
import neiro.place.ReadMark
import neiro.place.SeriesStand
import neiro.place.StandFacts
import neiro.uploads.ChapterListFilter
import neiro.uploads.ChapterUploads
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ContentAccess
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

    private fun stand(chapters: List<Chapter>, manga: Manga = Manga.create()): SeriesStand {
        val marks = listOfNotNull(chapters.lastOrNull { it.read }?.let { ReadMark(it.id, now, 60_000) })
        val settings = ChapterListFilter.Settings(emptySet(), ChapterUploads.Mode.ALL_UPLOADS, emptyList(), emptySet())
        return SeriesStand.of(
            StandFacts(manga, chapters, marks = marks, settings = settings),
            Instant.fromEpochMilliseconds(now),
            TimeZone.UTC,
        )
    }

    private fun candidate(stand: SeriesStand, lastRead: Int? = 1, favorite: Boolean = true) = HomeCandidate(
        manga = Manga.create().copy(favoriteAt = Instant.fromEpochMilliseconds(ago(500)).takeIf { favorite }),
        lastRead = lastRead?.let(::ago),
        stand = stand,
    )

    private fun newCount(candidate: HomeCandidate) = HomeChoice.news(candidate, now)?.count

    @Test
    fun `in the middle of a series until 45 days after`() {
        val waiting = stand(chapters(10, read = 5))
        HomeChoice.inSince(candidate(waiting, lastRead = 44), now) shouldBe ago(44)
        HomeChoice.inSince(candidate(waiting, lastRead = 46), now) shouldBe null
        HomeChoice.inSince(candidate(waiting, lastRead = null), now) shouldBe null
        HomeChoice.inSince(candidate(stand(chapters(5, read = 5))), now) shouldBe null
    }

    @Test
    fun `a new chapter brings a series back up`() {
        val caughtUp = stand(chapters(10, read = 9, fetched = 1))
        HomeChoice.inSince(candidate(caughtUp, lastRead = 5), now) shouldBe ago(1)
        HomeChoice.inSince(candidate(caughtUp, lastRead = 59), now) shouldBe ago(1)
        // It was there when the series was last read
        val left = stand(chapters(10, read = 9, fetched = 7))
        newCount(candidate(left, lastRead = 5)) shouldBe null
        HomeChoice.inSince(candidate(left, lastRead = 5), now) shouldBe ago(5)
    }

    @Test
    fun `a series outside the library counts once started`() {
        val tried = candidate(stand(chapters(10, read = 1)), favorite = false)
        HomeChoice.inSince(tried, now) shouldBe null
        val started = candidate(stand(chapters(10, read = 4)), favorite = false)
        HomeChoice.inSince(started, now) shouldBe ago(1)
    }

    @Test
    fun `a series outside the library stays when its locked next chapter opens`() {
        val opened = chapters(10, read = 4) {
            val unlockAt = Instant.fromEpochMilliseconds(ago(1))
            if (it.id == 5L) it.copy(contentAccess = ContentAccess.Scheduled(unlockAt)) else it
        }
        HomeChoice.inSince(candidate(stand(opened), lastRead = 3, favorite = false), now) shouldBe ago(3)
        // The same for one added after it opened
        val added = candidate(stand(opened), lastRead = 3)
            .copy(manga = Manga.create().copy(favoriteAt = Instant.fromEpochMilliseconds(now)))
        HomeChoice.inSince(added, now) shouldBe ago(3)
    }

    @Test
    fun `new chapters are for followed series that are nearly caught up`() {
        val fresh = stand(chapters(10, read = 9, fetched = 2))
        newCount(candidate(fresh, lastRead = 20)) shouldBe 1
        newCount(candidate(fresh, lastRead = 90)) shouldBe null
        newCount(candidate(fresh, lastRead = null)) shouldBe null
        newCount(candidate(fresh, lastRead = 20, favorite = false)) shouldBe null
        val old = stand(chapters(10, read = 9, fetched = 46))
        newCount(candidate(old, lastRead = 50)) shouldBe null
        val behind = chapters(20, read = 9) {
            if (it.id == 20L) it.copy(dateFetch = Instant.fromEpochMilliseconds(ago(1))) else it
        }
        newCount(candidate(stand(behind), lastRead = 5)) shouldBe null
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
            val manga = Manga.create().copy(
                status = status,
                nextUpdate = due?.let {
                    (Instant.fromEpochMilliseconds(now) + it.days).toLocalDateTime(TimeZone.UTC).date
                },
            )
            return HomeChoice.isWaiting(candidate(stand(chapters(5, read), manga), lastRead, favorite), now, soon)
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
        (MangaStatus.entries - setOf(MangaStatus.Ongoing, MangaStatus.Unknown)).forEach {
            waits(due = 2, status = it) shouldBe false
        }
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
        val stopped = stand(chapters(10, read = 5))
        HomeChoice.isStopped(candidate(stopped, lastRead = 90), now) shouldBe true
        HomeChoice.isStopped(candidate(stopped, lastRead = null), now) shouldBe true
        HomeChoice.isStopped(candidate(stopped, lastRead = 10), now) shouldBe false
        HomeChoice.isStopped(candidate(stopped, lastRead = 90, favorite = false), now) shouldBe false
        HomeChoice.isStopped(candidate(stand(chapters(10, read = 1)), lastRead = 90), now) shouldBe false
        HomeChoice.isStopped(candidate(stand(chapters(5, read = 5)), lastRead = 90), now) shouldBe false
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
}
