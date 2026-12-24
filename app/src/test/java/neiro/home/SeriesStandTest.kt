package neiro.home

import io.kotest.matchers.shouldBe
import neiro.home.SeriesStand.Kind
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter

class SeriesStandTest {

    private fun chapter(id: Long, read: Boolean = false, page: Int = 0) =
        Chapter.create().copy(id = id, read = read, lastPageRead = page)

    private val first = chapter(1, read = true)

    @Test
    fun `in the middle it is at the page the next chapter was left at`() {
        val next = chapter(2, page = 7)
        SeriesStand.of(Place(anchor = first, next = next, first = first), complete = true) shouldBe
            SeriesStand(Kind.MIDDLE, next, 7, first)
    }

    @Test
    fun `a chapter read before starts over`() {
        SeriesStand.of(Place(anchor = first, next = chapter(2, read = true, page = 7)), complete = false).page shouldBe
            0
    }

    @Test
    fun `with nothing left it is at the end of the last one read, finished only when no more come`() {
        val place = Place(anchor = chapter(3, read = true), first = first)
        SeriesStand.of(place, complete = false) shouldBe
            SeriesStand(Kind.UP_TO_DATE, chapter(3, read = true), SeriesStand.LAST, first)
        SeriesStand.of(place, complete = true).kind shouldBe Kind.FINISHED
    }

    @Test
    fun `nothing read is not started, no chapters is empty`() {
        SeriesStand.of(Place(first = chapter(1)), complete = false) shouldBe
            SeriesStand(Kind.NOT_STARTED, chapter(1), 0, chapter(1))
        SeriesStand.of(Place(), complete = false).kind shouldBe Kind.EMPTY
    }
}
