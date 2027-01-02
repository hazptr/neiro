package neiro.reader

import android.content.Context
import android.content.res.Resources
import android.graphics.Color
import android.os.SystemClock
import android.util.Log
import ca.mpreg.webgpuviewer.viewer.ImagePage
import ca.mpreg.webgpuviewer.viewer.ImageViewerContinuousState
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import eu.kanade.tachiyomi.ui.reader.loader.HttpPageLoader
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.model.ViewerChapters
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.reader.setting.ReaderSettingsViewModel
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.WebGpuViewer
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.WebGpuViewerContinuous
import io.kotest.assertions.withClue
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.shouldBe
import io.mockk.clearMocks
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import mihon.app.di.appGraph
import mihon.core.common.MangaOrdinal
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.domain.chapter.model.Chapter
import java.io.IOException

/**
 * What the high quality long strip asks for itself: the loader gives it that also when it may not load ahead. And what it
 * does once that comes in.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LongStripAheadTest {

    /** The pages asked for, as chapter and index. */
    private val asked = mutableListOf<Pair<Long, Int>>()

    /** The chapters whose list of pages was asked for. */
    private val lists = mutableListOf<Long>()

    private fun chapter(id: Long) =
        ReaderChapter(Chapter.create().copy(id = id, number = MangaOrdinal.parse("$id"))).also {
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

    /** The viewer and its strip on a screen 2280 high, with [current] opened after [prepare]. */
    private fun TestScope.open(
        current: ReaderChapter,
        prepare: (WebGpuViewerContinuous) -> Unit = {},
    ): Pair<WebGpuViewerContinuous, ImageViewerContinuousState> {
        mockSurroundings(StandardTestDispatcher(testScheduler))
        val viewer = WebGpuViewerContinuous(activity())
        val strip = viewer.viewerState as ImageViewerContinuousState
        strip.renderer.width = 1080
        strip.renderer.height = 2280
        testScheduler.advanceUntilIdle()
        prepare(viewer)
        viewer.setChapters(ViewerChapters(current, null, chapter(2)))
        return viewer to strip
    }

    private fun TestScope.drawFrame(strip: ImageViewerContinuousState) {
        strip.drawFrame()
        testScheduler.advanceUntilIdle()
    }

    private fun WebGpuViewerContinuous.show(page: ReaderPage, pageHeight: Int) {
        getPage(page).imagePage = mockk<ImagePage.ImageSingle>(relaxed = true) {
            every { width } returns 1080
            every { height } returns pageHeight
            every { isDecoded } returns true
        }
    }

    @Test
    fun `opening a chapter asks for the first pages only, and not for the next chapter`() = runTest {
        val (viewer, strip) = open(chapter(1).apply { load() })
        drawFrame(strip)

        asked.toSet() shouldBe List(4) { 1L to it }.toSet()
        lists shouldBe emptyList()
        viewer.destroy()
    }

    /** Every page asked for comes in, [pageHeight] high, until no frame asks for another. Gives the last one. */
    private fun TestScope.fillScreen(
        viewer: WebGpuViewerContinuous,
        strip: ImageViewerContinuousState,
        pages: List<ReaderPage>,
        pageHeight: Int,
    ): Int {
        val shown = mutableSetOf<Int>()
        do {
            val new = asked.map { it.second }.toSet() - shown
            new.forEach { viewer.show(pages[it], pageHeight) }
            shown += new
            drawFrame(strip)
        } while (new.isNotEmpty())
        shown shouldBe (0..shown.max()).toSet()
        return shown.max()
    }

    @Test
    fun `short pages are asked for until they fill the screen, and then no more`() = runTest {
        val chapter = chapter(1).apply { load() }
        val (viewer, strip) = open(chapter)
        val last = fillScreen(viewer, strip, chapter.pages!!, pageHeight = 400)

        last shouldBeGreaterThanOrEqual 5
        last shouldBe strip.pagesBelow
        lists shouldBe emptyList()
        val before = asked.size
        repeat(3) { drawFrame(strip) }
        asked.size shouldBe before
        viewer.destroy()
    }

    @Test
    fun `zooming out asks for the pages that come on screen`() = runTest {
        val chapter = chapter(1).apply { load() }
        val (viewer, strip) = open(chapter)
        fillScreen(viewer, strip, chapter.pages!!, pageHeight = 1600) shouldBe 3

        strip.scale = 0.17f
        drawFrame(strip)
        fillScreen(viewer, strip, chapter.pages!!, pageHeight = 1600) shouldBeGreaterThanOrEqual 8
        viewer.destroy()
    }

    @Test
    fun `pages that come in after zooming out leave the menu as it is`() = runTest {
        val chapter = chapter(1).apply { load() }
        val (viewer, strip) = open(chapter)
        val _ = fillScreen(viewer, strip, chapter.pages!!, pageHeight = 1600)
        strip.isPanning = true
        drawFrame(strip)
        strip.isScaleAnimating = true
        strip.scale = 0.17f
        strip.isScaleAnimating = false
        strip.isPanning = false
        clearMocks(viewer.activity, answers = false)

        val _ = fillScreen(viewer, strip, chapter.pages!!, pageHeight = 1600)
        verify(atLeast = 1) { viewer.activity.onPageSelected(any(), any()) }
        verify(exactly = 0) { viewer.activity.hideMenu() }
        verify(exactly = 0) { viewer.activity.showMenu() }
        viewer.destroy()
    }

    @Test
    fun `short pages already loaded are shown until they fill the screen`() = runTest {
        val chapter = chapter(1).apply { load() }
        val shown = List(14) { CompletableDeferred<Unit>() }
        val (viewer, strip) = open(chapter) { viewer ->
            chapter.pages!!.forEach { page ->
                page.status = Page.State.Ready
                page.stream = {
                    viewer.show(page, 400)
                    val _ = shown[page.index].complete(Unit)
                    throw IOException("Shown already")
                }
            }
        }
        for (index in 0..5) {
            drawFrame(strip)
            // Else it isn't on its way, and waiting for it would take forever
            val isIdle = viewer.getPage(chapter.pages!![index]).state == WebGpuViewer.PageState.IDLE
            withClue("page $index") { (!isIdle || shown[index].isCompleted) shouldBe true }
            shown[index].await()
        }
        viewer.destroy()
    }
}
