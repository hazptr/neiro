package neiro.library

import io.kotest.matchers.shouldBe
import mihon.core.common.MangaOrdinal
import neiro.chapters.chapterNumber
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter

class ContinueChapterTest {

    private fun chapter(id: Long, number: Double, read: Boolean, group: String = "A", language: String = "en") =
        Chapter.create().copy(
            id = id,
            number = MangaOrdinal.parse(number.toString()),
            read = read,
            language = language,
            scanlators = listOf(group),
        )

    private fun next(shown: List<Chapter>, last: Chapter, all: List<Chapter> = shown) =
        ContinueChapter.of(shown, all, last.id, last.chapterNumber)?.id

    @Test
    fun `an unfinished chapter goes on, a finished one gives the next`() {
        val one = chapter(1, 1.0, read = true)
        val two = chapter(2, 2.0, read = false)
        next(listOf(one, two), two) shouldBe 2
        next(listOf(one, two), one) shouldBe 2
    }

    @Test
    fun `a series read to its end has none, whichever chapter was read last`() {
        val chapters = (1L..4L).map { chapter(it, it.toDouble(), read = true) }
        chapters.forEach { next(chapters, it) shouldBe null }
    }

    @Test
    fun `a last chapter no longer listed doesn't start the series over`() {
        val last = chapter(9, 3.0, read = true, group = "B")
        val shown = listOf(chapter(1, 1.0, read = false), chapter(2, 2.0, read = false), chapter(3, 3.0, read = false))
        next(shown, last, all = shown + last) shouldBe null
        val four = chapter(4, 4.0, read = false)
        next(shown + four, last, all = shown + four + last) shouldBe 4
    }

    @Test
    fun `other uploads of read chapters are read`() {
        val shown = listOf(
            chapter(1, 1.0, read = true),
            chapter(2, 2.0, read = true),
            chapter(3, 2.0, read = false),
            chapter(4, 1.0, read = false, group = "B"),
            chapter(5, 1.0, read = false, language = "fr"),
        )
        next(shown, shown[1]) shouldBe null
    }

    @Test
    fun `another season's same numbers by the same group are unread`() {
        val shown = listOf(
            chapter(1, 1.0, read = true),
            chapter(2, 2.0, read = true),
            chapter(3, 1.0, read = false),
        )
        next(shown, shown[1]) shouldBe 3
    }
}
