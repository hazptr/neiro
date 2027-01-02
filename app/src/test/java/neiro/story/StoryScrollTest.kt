package neiro.story

import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.ui.manga.ChapterList
import io.kotest.matchers.shouldBe
import mihon.core.common.MangaOrdinal
import neiro.place.SeriesStand
import neiro.place.SeriesStand.Kind
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter

class StoryScrollTest {

    private fun chapter(id: Int, number: String? = id.toString(), name: String = "", read: Boolean = id < 4) =
        Chapter.create().copy(id = id.toLong(), number = number?.let(MangaOrdinal::parse), name = name, read = read)

    private fun row(chapter: Chapter): ChapterList = ChapterList.Item(chapter, Download.State.NOT_DOWNLOADED)

    private val gap = ChapterList.MissingCount("5-8", 2)

    /** Newest first; 6 and 7 are missing. */
    private val listed = listOf(9, 8).map { row(chapter(it)) } + gap + (5 downTo 1).map { row(chapter(it)) }

    private fun list(
        listed: List<ChapterList> = this.listed,
        fromPlace: Boolean = false,
        open: Boolean = false,
        here: Int = 4,
    ) = StoryList.of(listed, true, SeriesStand(Kind.MIDDLE, chapter(here)), fromPlace, open)

    @Test
    fun `each row says its number, a gap its first one`() {
        val labels = chapterLabels(list())
        labels["chapter-9"] shouldBe "9"
        labels["missing-count-5-8"] shouldBe "6"
        labels["chapter-1"] shouldBe "1"
        labels["story-chips"] shouldBe null
    }

    @Test
    fun `newest first and in reading order they say the same`() {
        val turned = chapterLabels(list(fromPlace = true, open = true))
        val plain = chapterLabels(list())
        (turned - "story-lead") shouldBe (plain - "story-lead")
        turned["story-lead"] shouldBe "1"
        plain["story-lead"] shouldBe "9"
    }

    @Test
    fun `without a number it is the name, and without either nothing`() {
        val rows = listOf(chapter(1, "10.5"), chapter(2, null, " Epilogue "), chapter(3, null)).map(::row)
        val labels = chapterLabels(list(rows))
        labels["chapter-1"] shouldBe "10.5"
        labels["chapter-2"] shouldBe "Epilogue"
        labels["chapter-3"].orEmpty() shouldBe ""
    }

    @Test
    fun `uploads of one chapter say the same`() {
        val labels = chapterLabels(list(listOf(chapter(1, "7"), chapter(2, "7")).map(::row)))
        labels["chapter-1"] shouldBe labels["chapter-2"]
    }

    @Test
    fun `the place is where its row is listed, in every order`() {
        // 9 8 gap 5 4
        list().placeIndex shouldBe 4
        // 4 5 gap 8 9, and with 1 to 3 before it
        list(fromPlace = true).placeIndex shouldBe 0
        list(fromPlace = true, open = true).placeIndex shouldBe 3
        // Not listed
        list(here = 6).placeIndex shouldBe null
    }
}
