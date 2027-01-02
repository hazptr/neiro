package neiro.flows

import androidx.compose.foundation.layout.Box
import androidx.compose.ui.platform.ComposeView
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.TransitionPage
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.WebGpuViewer
import io.mockk.every
import io.mockk.mockk
import tachiyomi.domain.chapter.model.Chapter

/** The high quality reader's own page between two chapters has the way to a missing source. Its viewer needs a phone. */
class SourceBetweenChaptersFlow : Flow() {
    override val comics = emptyList<Comic>()

    override fun fill(home: Home) {
        home.isSetUp()
        home.library("Nightjar")
        home.onDatabase { it.exec("UPDATE manga SET source_id = 99") }
        home.store()
    }

    override val parts = listOf<Phone.() -> Unit>({
        openPage("Nightjar")
        tap("Chapter 4")
        val reader = goToReader()
        val viewer = mockk<WebGpuViewer>(relaxed = true) {
            every { activity } returns reader
            every { readerThemedContext } returns reader
        }
        fun chapter(number: Int) = ReaderChapter(
            Chapter.create().copy(id = 100L + number, mangaId = 1, url = "/1/$number", name = "Chapter $number"),
        )
        val next = chapter(5)
        val page = TransitionPage(viewer, chapter(4), next)
        reader.setContentView(ComposeView(reader).apply { setContent { Box { with(page) { Content() } } } })
        see("Chapter 5")
        seeNo("Get source")
        next.state = ReaderChapter.State.Error(IllegalStateException("No such source"))
        see("Get source")
        see("No such source")
    })
}
