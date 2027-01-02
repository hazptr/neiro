package neiro.place

import io.kotest.matchers.shouldBe
import mihon.core.common.MangaOrdinal
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import kotlin.time.Instant

/** Which of the chapters opened says where the user is, and what reading one takes. */
class PlaceTest {

    /** Chapters 1 to [count] by id and number, the first [read] of them read. */
    private fun chapters(count: Int, read: Int, change: (Chapter) -> Chapter = { it }) = (1..count).map {
        change(Chapter.create().copy(id = it.toLong(), number = MangaOrdinal("$it"), read = it <= read))
    }

    private fun List<Chapter>.at(id: Long, page: Int) = map { if (it.id == id) it.copy(lastPageRead = page) else it }

    private fun mark(id: Long, seconds: Int = 60, moved: Boolean = false) = ReadMark(id, 1, seconds * 1000L, moved)

    private fun through(chapters: List<Chapter>, vararg marks: ReadMark) =
        ReadThrough(chapters, chapters, marks.toList(), Instant.fromEpochSeconds(0), held = emptySet()) { emptyList() }

    private fun place(chapters: List<Chapter>, vararg marks: ReadMark) = Place.of(through(chapters, *marks))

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

    /** The pace after reading chapters for [seconds] each, all but the [unfinished] to their end. */
    private fun pace(vararg seconds: Int, unfinished: Set<Long> = emptySet()): Long? {
        val chapters = chapters(20, read = seconds.size) { if (it.id in unfinished) it.copy(read = false) else it }
        // Newest first
        val marks = seconds.indices.map { mark(seconds.size - it.toLong(), seconds[it]) }
        return through(chapters, *marks.toTypedArray()).pace?.div(1000)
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
}
