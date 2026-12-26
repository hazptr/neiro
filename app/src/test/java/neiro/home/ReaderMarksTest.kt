package neiro.home

import io.kotest.matchers.shouldBe
import neiro.place.ReadMark
import org.junit.jupiter.api.Test

class ReaderMarksTest {

    private val marks = ReaderMarks()

    private fun mark(chapterId: Long, page: Int, now: Long, offset: Double = 0.0) =
        marks.of(chapterId, page, offset, at = 7, now = now)

    @Test
    fun `a look into another chapter has neither the time nor the page of the one before`() {
        marks.resumed(now = 0)
        marks.opened(chapterId = 5, page = 0, now = 1_000)
        mark(5, page = 9, now = 300_000) shouldBe ReadMark(5, at = 7, duration = 299_000, moved = true)
        // From the chapter list, on the page it was left on
        marks.opened(chapterId = 6, page = 4, now = 300_000)
        mark(6, page = 4, now = 302_000) shouldBe ReadMark(6, at = 7, duration = 2_000, moved = false)
        mark(6, page = 4, now = 302_000, offset = 0.5).moved shouldBe true
        mark(6, page = 5, now = 302_000).moved shouldBe true
    }

    @Test
    fun `coming back to the reader starts the time again, and to a chapter keeps the page it opened on`() {
        marks.resumed(now = 0)
        marks.opened(chapterId = 5, page = 0, now = 0)
        marks.resumed(now = 60_000)
        mark(5, page = 0, now = 61_000).duration shouldBe 1_000
        marks.opened(chapterId = 6, page = 0, now = 70_000)
        marks.opened(chapterId = 5, page = 9, now = 80_000)
        mark(5, page = 9, now = 81_000).moved shouldBe true
    }
}
