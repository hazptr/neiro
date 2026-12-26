package neiro.place

import io.kotest.matchers.shouldBe
import neiro.place.SeriesStand.Kind
import neiro.story.chaptersIn
import neiro.uploads.ChapterListFilter
import neiro.uploads.ChapterUploads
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

    @Test
    fun `read in with every chapter hidden it is neither up to date nor finished`() {
        val all = listOf(first, chapter(2))
        val place = Place.of(shown = emptyList(), all = all, marks = listOf(ReadMark(1, at = 1, duration = 60_000)))
        place.anchor shouldBe first
        SeriesStand.of(place, complete = false) shouldBe SeriesStand(Kind.EMPTY)
        SeriesStand.of(place, complete = true) shouldBe SeriesStand(Kind.EMPTY)
    }

    @Test
    fun `with its language hidden the last read chapter alone doesn't make a series up to date`() {
        val settings = ChapterListFilter.Settings(setOf("en"), ChapterUploads.Mode.ALL_UPLOADS, emptyList(), emptySet())
        val all = listOf(first, chapter(2), chapter(3)).map { it.copy(language = "en") }
        PlaceReader.listed(all, settings, keepId = 1) shouldBe emptyList()
        // One that is halfway can still be gone on with
        PlaceReader.listed(all, settings, keepId = 2) shouldBe listOf(all[1])
        val more = all + chapter(4).copy(language = "fr")
        PlaceReader.listed(more, settings, keepId = 1) shouldBe listOf(more[0], more[3])
    }

    @Test
    fun `hidden chapters count as the list would have them`() {
        val uploads = listOf(1 to "a", 1 to "b", 2 to "a").mapIndexed { index, (number, group) ->
            chapter(index + 1L).copy(number = number.toString(), scanlators = listOf(group))
        }
        chaptersIn(uploads, ChapterUploads.Mode.ONE_PER_CHAPTER) shouldBe 2
        chaptersIn(uploads, ChapterUploads.Mode.ALL_UPLOADS) shouldBe 3
    }

    @Test
    fun `what is left counts a chapter in whichever upload is listed`() {
        fun upload(id: Long, number: Int?) = chapter(id).copy(number = number?.toString())
        val ahead = listOf(upload(1, 63), upload(2, 64), upload(3, 65), upload(4, null))
        val stand = SeriesStand(Kind.MIDDLE, ahead.first(), ahead = ahead)
        stand.left(ahead) shouldBe 4
        // Another group's upload picked for the first: the list goes on with the group before
        stand.left(listOf(upload(1, 63), upload(12, 64), upload(13, 65), upload(4, null))) shouldBe 4
        // Filtered off the list
        stand.left(listOf(upload(12, 64), upload(5, null))) shouldBe 1
    }

    @Test
    fun `with Downloaded only on every button opens a downloaded chapter`() {
        val downloaded = listOf(chapter(4, page = 2), chapter(6))
        SeriesStand.of(
            Place(first, chapter(2), listOf(chapter(2)), downloaded, first = first),
            complete = false,
        ) shouldBe
            SeriesStand(Kind.MIDDLE, chapter(4, page = 2), 2, first, downloaded)
        SeriesStand.of(Place(first = chapter(1), downloaded = downloaded), complete = false) shouldBe
            SeriesStand(Kind.NOT_STARTED, chapter(4, page = 2), 2, chapter(4, page = 2), downloaded)
        val finished = Place(anchor = chapter(9, read = true), first = first, downloaded = downloaded)
        SeriesStand.of(finished, complete = true).first?.id shouldBe 4
    }

    @Test
    fun `without a downloaded one it stays where it is and has nothing to open`() {
        val none = emptyList<Chapter>()
        val middle = SeriesStand.of(Place(first, chapter(2), listOf(chapter(2)), none, first = first), complete = false)
        middle shouldBe SeriesStand(Kind.MIDDLE, chapter(2), 0, first, none, isMissing = true)
        SeriesStand.of(Place(first = chapter(1), downloaded = none), complete = false).isMissing shouldBe true
        val read = Place(anchor = first, first = first, downloaded = none)
        SeriesStand.of(read, complete = true).isMissing shouldBe true
        SeriesStand.of(read, complete = false).isMissing shouldBe false
        SeriesStand.of(Place(downloaded = none), complete = false) shouldBe SeriesStand(Kind.EMPTY)
    }
}
