package neiro.story

import io.kotest.matchers.shouldBe
import neiro.place.SeriesStand.Kind
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter

class SeriesFactTest {

    private fun chapters(all: Int, read: Int) =
        List(all) { Chapter.create().copy(id = it + 1L, read = it < read) }

    private fun fact(stands: Kind, all: Int, read: Int, nextDay: String? = null) =
        SeriesFact.of(stands, chapters(all, read), nextDay)

    @Test
    fun `a series not started has so many chapters`() {
        fact(Kind.NOT_STARTED, 48, 0) shouldBe SeriesFact.Chapters(48)
        fact(Kind.NOT_STARTED, 1, 0, "Friday") shouldBe SeriesFact.Chapters(1)
    }

    @Test
    fun `in the middle all unread ones count, also those before your place`() {
        fact(Kind.MIDDLE, 48, 38, "Friday") shouldBe SeriesFact.Unread(10)
        val skipped = chapters(48, 38).mapIndexed { at, it -> if (at < 3) it.copy(read = false) else it }
        SeriesFact.of(Kind.MIDDLE, skipped, null) shouldBe SeriesFact.Unread(13)
    }

    @Test
    fun `read again nothing is unread`() {
        fact(Kind.MIDDLE, 48, 48) shouldBe SeriesFact.Chapters(48)
    }

    @Test
    fun `up to date the next chapter counts, where its day is known`() {
        fact(Kind.UP_TO_DATE, 48, 48, "Friday") shouldBe SeriesFact.Next("Friday")
        fact(Kind.UP_TO_DATE, 48, 48) shouldBe SeriesFact.Chapters(48)
    }

    @Test
    fun `a finished series has no next chapter`() {
        fact(Kind.FINISHED, 48, 48, "Friday") shouldBe SeriesFact.Chapters(48)
    }

    @Test
    fun `without a chapter to count nothing is said`() {
        Kind.entries.forEach { fact(it, 0, 0, "Friday") shouldBe null }
    }
}
