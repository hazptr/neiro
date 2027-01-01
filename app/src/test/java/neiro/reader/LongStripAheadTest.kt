package neiro.reader

import android.content.Context
import android.content.res.Resources
import android.graphics.Color
import android.os.SystemClock
import android.util.Log
import ca.mpreg.webgpuviewer.viewer.ImageViewerContinuousState
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import eu.kanade.tachiyomi.ui.reader.loader.HttpPageLoader
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.model.ViewerChapters
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.setting.ReaderSettingsViewModel
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.WebGpuViewerContinuous
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import mihon.app.di.appGraph
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.domain.chapter.model.Chapter

/** What the high quality long strip asks for itself. The loader gives it that also when it may not load ahead. */
@OptIn(ExperimentalCoroutinesApi::class)
class LongStripAheadTest {

    /** The pages asked for, as chapter and index. */
    private val asked = mutableSetOf<Pair<Long, Int>>()

    /** The chapters whose list of pages was asked for. */
    private val lists = mutableListOf<Long>()

    private fun chapter(id: Long) = ReaderChapter(Chapter.create().copy(id = id, number = "$id")).also {
        it.pageLoader = mockk<HttpPageLoader>(relaxed = true) {
            coEvery { loadPage(any()) } coAnswers {
                asked += id to firstArg<ReaderPage>().index
                awaitCancellation()
            }
        }
    }

    private fun ReaderChapter.load() {
        state = ReaderChapter.State.Loaded(List(14) { index -> ReaderPage(index).also { it.chapter = this } })
    }

    private fun activity(): ReaderActivity {
        val settings = ReaderSettingsViewModel(
            mockk(relaxed = true) { every { state } returns MutableStateFlow(mockk(relaxed = true)) },
            ReaderPreferences(InMemoryPreferenceStore()),
            mockk(relaxed = true),
        )
        return mockk(relaxed = true) {
            every { settingsViewModel } returns settings
            coEvery { viewModel.preload(any()) } answers {
                val chapter = firstArg<ReaderChapter>()
                lists += chapter.chapter.id
                chapter.load()
            }
        }
    }

    private fun ImageViewerContinuousState.drawFrame() {
        val _ = javaClass.getDeclaredMethod("captureRenderState").apply { isAccessible = true }.invoke(this)
    }

    /** What Android, the app and the threads are to the viewer; all coroutines run on [dispatcher]. */
    private fun mockSurroundings(dispatcher: CoroutineDispatcher) {
        Dispatchers.setMain(dispatcher)
        val main = Dispatchers.Main
        mockkStatic(Dispatchers::class)
        every { Dispatchers.Main } returns main
        every { Dispatchers.Default } returns dispatcher
        every { Dispatchers.IO } returns dispatcher
        // The renderer logs that there is no GPU
        mockkStatic(Log::class)
        every { Log.e(any(), any(), any()) } returns 0
        mockkStatic(SystemClock::class)
        every { SystemClock.uptimeMillis() } returns 0
        mockkStatic(Color::class)
        every { Color.rgb(any<Int>(), any(), any()) } returns 0
        mockkStatic(Resources::class)
        every { Resources.getSystem() } returns mockk(relaxed = true)
        mockkStatic("mihon.app.di.AppGraphUtilsKt")
        every { any<Context>().appGraph } returns mockk(relaxed = true)
    }

    @AfterEach
    fun close() = Dispatchers.resetMain()

    @Test
    fun `opening a chapter asks for the first pages only, and not for the next chapter`() = runTest {
        mockSurroundings(StandardTestDispatcher(testScheduler))
        val viewer = WebGpuViewerContinuous(activity())
        val strip = viewer.viewerState as ImageViewerContinuousState
        strip.renderer.width = 1080
        strip.renderer.height = 2280
        testScheduler.advanceUntilIdle()

        viewer.setChapters(ViewerChapters(chapter(1).apply { load() }, null, chapter(2)))
        strip.drawFrame()
        testScheduler.advanceUntilIdle()

        asked shouldBe List(4) { 1L to it }.toSet()
        lists shouldBe emptyList()
        viewer.destroy()
    }
}
