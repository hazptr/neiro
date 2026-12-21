package neiro.chapters

import io.kotest.matchers.shouldBe
import neiro.chapters.ChapterCountKind.CHAPTERS
import neiro.chapters.ChapterCountKind.HIDDEN_DOWNLOADS
import neiro.chapters.ChapterCountKind.MISSING
import org.junit.jupiter.api.Test

class ChapterListHeaderTest {

    @Test
    fun `only the chapters when nothing is missing or hidden`() {
        chapterCounts(chapters = 190, missing = 0, hiddenDownloads = 0) shouldBe listOf(ChapterCount(CHAPTERS, 190))
    }

    @Test
    fun `no chapters still says so`() {
        chapterCounts(chapters = 0, missing = 0, hiddenDownloads = 0) shouldBe listOf(ChapterCount(CHAPTERS, 0))
    }

    @Test
    fun `missing and hidden downloads follow in that order`() {
        chapterCounts(chapters = 190, missing = 2, hiddenDownloads = 3) shouldBe listOf(
            ChapterCount(CHAPTERS, 190),
            ChapterCount(MISSING, 2),
            ChapterCount(HIDDEN_DOWNLOADS, 3),
        )
    }

    @Test
    fun `hidden downloads without missing chapters`() {
        chapterCounts(chapters = 12, missing = 0, hiddenDownloads = 1) shouldBe listOf(
            ChapterCount(CHAPTERS, 12),
            ChapterCount(HIDDEN_DOWNLOADS, 1),
        )
    }
}
