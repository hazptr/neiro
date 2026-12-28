package neiro.story

import androidx.compose.runtime.saveable.SaverScope
import io.kotest.matchers.shouldBe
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
    fun `uploads are listed as long as they are open`() {
        val (first, second) = (1L..2L).map { Chapter.create().copy(id = it) }
        val uploads = SeriesUploads(Manga.create(), ChapterCopies(first, listOf(second)))
        val view = StoryView(foldOpen = true)
        view.toggle(uploads)
        view.lists(uploads) shouldBe true
        view.toggle(uploads)
        view.lists(uploads) shouldBe false
    }
}
