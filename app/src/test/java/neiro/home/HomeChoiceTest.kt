package neiro.home

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.ContentRating
import tachiyomi.domain.manga.model.Manga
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
                    number = it.toString(),
                    read = it <= read,
                    dateFetch = Instant.fromEpochMilliseconds(ago(fetched)),
                ),
            )
        }

    private fun List<Chapter>.at(id: Long, page: Int) = map { if (it.id == id) it.copy(lastPageRead = page) else it }

    private fun mark(id: Long, seconds: Int = 60, moved: Boolean = false) = ReadMark(id, now, seconds * 1000L, moved)

    private fun place(chapters: List<Chapter>, vararg marks: ReadMark) = Place.of(chapters, chapters, marks.toList())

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
        SeriesStand.of(place, complete = false).ahead shouldBe place.ahead
        HomeChoice.newSince(candidate(place, lastRead = 1), now) shouldBe null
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
        HomeChoice.newSince(candidate(left, lastRead = 5), now) shouldBe null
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
        HomeChoice.newSince(candidate(fresh, lastRead = 20), now) shouldBe ago(2)
        HomeChoice.newSince(candidate(fresh, lastRead = 90), now) shouldBe null
        HomeChoice.newSince(candidate(fresh, lastRead = null), now) shouldBe null
        HomeChoice.newSince(candidate(fresh, lastRead = 20, favorite = false), now) shouldBe null
        val old = place(chapters(10, read = 9, fetched = 46), mark(9))
        HomeChoice.newSince(candidate(old, lastRead = 50), now) shouldBe null
        val behind = chapters(20, read = 9) {
            if (it.id == 20L) it.copy(dateFetch = Instant.fromEpochMilliseconds(ago(1))) else it
        }
        HomeChoice.newSince(candidate(place(behind, mark(9)), lastRead = 5), now) shouldBe null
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
}
