package neiro.reader

import eu.kanade.tachiyomi.ui.reader.model.ChapterTransition
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.model.ViewerChapters
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.viewer.viewerItems
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import mihon.core.common.MangaOrdinal
import neiro.chapters.chapterNumber
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.domain.chapter.model.Chapter

class HighQualityReaderTest {

    private fun chapter(number: Double, isLoaded: Boolean = true) = ReaderChapter(
        Chapter.create().copy(id = (number * 10).toLong(), number = MangaOrdinal.parse(number.toString())),
    ).also { chapter ->
        if (isLoaded) {
            chapter.state = ReaderChapter.State.Loaded(listOf(ReaderPage(0).also { it.chapter = chapter }))
        }
    }

    @Test
    fun `transitions show where the standard reader has them`() {
        val current = chapter(5.0)
        for (always in listOf(true, false)) {
            for (isLoaded in listOf(true, false)) {
                for (previous in listOf(4.0, 4.5, 3.0, -1.0).map { chapter(it, isLoaded) }) {
                    for (next in listOf(5.5, 6.0, 7.0, -1.0).map { chapter(it, isLoaded) }) {
                        val items = viewerItems(ViewerChapters(current, previous, next), always)
                        withClue("${previous.chapter.chapterNumber} ${next.chapter.chapterNumber} $isLoaded $always") {
                            HighQualityReader.showsTransition(previous, current, always) shouldBe
                                items.any { it is ChapterTransition.Prev }
                            HighQualityReader.showsTransition(current, next, always) shouldBe
                                items.any { it is ChapterTransition.Next }
                        }
                    }
                }
            }
        }
    }

    /** Three pages of 300, 1000 and 500 pixels, 50 apart, on a screen of 1000 with 100 of the first above it. */
    private fun pageAt(x: Float, y: Float, scale: Float = 1f, offsetX: Float = 0f) = HighQualityReader.stripPageAt(
        x = x,
        y = y,
        scale = scale,
        offsetX = offsetX,
        scrollY = 100f,
        height = 1000,
        pages = sequenceOf(300, 1000, 500),
        pageHeight = { it.toFloat() },
        slotHeight = { it + 50f },
    )

    @Test
    fun `a press in a strip hits the page under it`() {
        pageAt(0.5f, 0f) shouldBe 300
        pageAt(0.5f, 0.19f) shouldBe 300
        pageAt(0.5f, 0.26f) shouldBe 1000
        pageAt(0.5f, 0.99f) shouldBe 1000
        // Zoomed out and in
        pageAt(0.5f, 0.8f, scale = 0.5f) shouldBe 500
        pageAt(0.5f, 0.3f, scale = 2f) shouldBe 300
    }

    @Test
    fun `a press beside or between the pages of a strip hits none`() {
        pageAt(0.5f, 0.22f) shouldBe null
        pageAt(0.2f, 0.05f, scale = 0.5f) shouldBe null
        pageAt(0.3f, 0.05f, scale = 0.5f) shouldBe 300
        pageAt(0.2f, 0.05f, scale = 0.5f, offsetX = -0.2f) shouldBe 300
        pageAt(0.5f, 0.99f, scale = 0.3f) shouldBe null
    }

    @Test
    fun `a press on a double page hits the half under it`() {
        HighQualityReader.isOnLeftPage(0.4f, scale = 1f, spreadX = 0f) shouldBe true
        HighQualityReader.isOnLeftPage(0.6f, scale = 1f, spreadX = 0f) shouldBe false
        // Moved half a screen to the left, twice as large
        HighQualityReader.isOnLeftPage(0.4f, scale = 2f, spreadX = -0.25f) shouldBe false
    }

    @Test
    fun `strips and pages are cropped by a setting each`() {
        val preferences = ReaderPreferences(InMemoryPreferenceStore())
        HighQualityReader.cropBorders(preferences, isPaged = false).set(true)
        preferences.cropBordersWebtoon.get() shouldBe true
        preferences.cropBorders.get() shouldBe false
        HighQualityReader.cropBorders(preferences, isPaged = true).set(true)
        preferences.cropBorders.get() shouldBe true
    }
}
