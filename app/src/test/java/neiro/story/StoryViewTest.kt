package neiro.story

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.ui.geometry.Rect
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.runTest
import neiro.look.LookMotion
import neiro.look.UnfoldPlace
import neiro.uploads.ChapterCopies
import neiro.uploads.SeriesUploads
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga

class StoryViewTest {

    @Test
    fun `what is open stays so when the screen turns`() {
        val (first, second, third) = (1L..3L).map { Chapter.create().copy(id = it) }
        val uploads = SeriesUploads(Manga.create(), ChapterCopies(first, listOf(second)))
        val view = StoryView(foldOpen = true)
        view.openGroups(at = "Alpha")
        view.toggle(uploads)

        val turned = with(StoryView.Saver) { SaverScope { true }.save(view).let { restore(it!!)!! } }
        turned.foldOpen shouldBe true
        turned.aboutOpen shouldBe false
        turned.groupsOpen shouldBe true
        turned.groupsAt shouldBe "Alpha"
        turned.isOpen(uploads) shouldBe true
        turned.isOpen(SeriesUploads(Manga.create(), ChapterCopies(third, emptyList()))) shouldBe false
    }

    @Test
    fun `what arrives under the cover waits while it would move what is under the finger`() {
        fun at(first: Int, offset: Int) = StoryView(foldOpen = true).apply {
            list = LazyListState(first, offset)
            frame = Rect(0f, 100f, 100f, 500f)
            topBarHeight = 150
        }
        at(0, 0).isStill() shouldBe true
        at(0, 300).isStill() shouldBe true
        // Under the bar, with the header's foot still in sight
        at(0, 400).isStill() shouldBe false
        at(1, 0).isStill() shouldBe true

        val touched = at(0, 0)
        touched.touches.heard(isDown = true, isNew = true)
        touched.isStill() shouldBe false
        touched.touches.heard(isDown = false, isNew = false)
        touched.isStill() shouldBe true
    }

    @Test
    fun `beside chapters neither the series nor they may be moving`() = runTest {
        val pane = ScrollState(0)
        var isGliding = false
        val chapters = mockk<LazyListState> { every { isScrollInProgress } answers { isGliding } }
        val view = StoryView(foldOpen = true).apply {
            this.pane = pane
            list = chapters
            frame = Rect(0f, 100f, 100f, 500f)
        }
        view.isStill() shouldBe true
        pane.scroll { view.isStill() shouldBe false }
        view.isStill() shouldBe true
        isGliding = true
        view.isStill() shouldBe false
    }

    @Test
    fun `uploads are listed until they are shut`() = runTest {
        val (first, second) = (1L..2L).map { Chapter.create().copy(id = it) }
        val uploads = SeriesUploads(Manga.create(), ChapterCopies(first, listOf(second)))
        val view = StoryView(foldOpen = true)
        view.unfolds.begin(backgroundScope + BroadcastFrameClock(), LookMotion(), leastRow = 50f)
        view.toggle(uploads)
        view.lists(uploads) shouldBe true

        val part = UploadsPart(setOf(1, 2), row = 0, UnfoldPlace(), share = 1f)
        view.unfolds.move(part, isOpening = false)
        view.toggle(uploads)
        view.isOpen(uploads) shouldBe false
        view.lists(uploads) shouldBe true
        view.unfolds.settle()
        view.lists(uploads) shouldBe false
    }
}
