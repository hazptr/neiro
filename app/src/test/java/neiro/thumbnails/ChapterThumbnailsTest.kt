package neiro.thumbnails

import eu.kanade.tachiyomi.data.coil.ChapterThumbnailImage
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.ChapterThumbnail

class ChapterThumbnailsTest {

    @Test
    fun `a title without a choice follows the default`() {
        ChapterThumbnails.shown("", default = true) shouldBe true
        ChapterThumbnails.shown("", default = false) shouldBe false
        ChapterThumbnails.shown("unknown", default = true) shouldBe true
    }

    @Test
    fun `a title's own choice wins over the default`() {
        ChapterThumbnails.shown(ChapterThumbnails.HIDDEN, default = true) shouldBe false
        ChapterThumbnails.shown(ChapterThumbnails.SHOWN, default = false) shouldBe true
    }

    @Test
    fun `a choice equal to the default is not kept`() {
        ChapterThumbnails.choiceFor(shown = true, default = true) shouldBe ""
        ChapterThumbnails.choiceFor(shown = false, default = false) shouldBe ""
        ChapterThumbnails.choiceFor(shown = false, default = true) shouldBe ChapterThumbnails.HIDDEN
        ChapterThumbnails.choiceFor(shown = true, default = false) shouldBe ChapterThumbnails.SHOWN
    }

    @Test
    fun `only chapters with a thumbnail get an image, and only while shown`() {
        val thumbnail = ChapterThumbnail("https://example.test/c1.jpg", 0.7)
        ChapterThumbnails.image(3L, thumbnail, shown = true) shouldBe
            ChapterThumbnailImage(3L, "https://example.test/c1.jpg")
        ChapterThumbnails.image(3L, thumbnail, shown = false) shouldBe null
        ChapterThumbnails.image(3L, null, shown = true) shouldBe null
    }
}
