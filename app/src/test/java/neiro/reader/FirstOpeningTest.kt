package neiro.reader

import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.ReaderViewModel
import eu.kanade.tachiyomi.ui.reader.loader.PageLoader
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.model.ViewerChapters
import eu.kanade.tachiyomi.ui.reader.setting.ReadingMode
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class FirstOpeningTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val manga = Manga.create().copy(id = 1)
    private val state = MutableStateFlow(ReaderViewModel.State(manga = manga))
    private val shown = ArrayList<ReadingMode>()
    private val kept = ArrayList<PageShape>()
    private val measured = ArrayList<Int>()
    private val modes = mockk<AutomaticMode> {
        every { needsShape(manga) } answers { kept.isEmpty() }
        every { remember(manga, any()) } answers { kept += secondArg<PageShape>() }
        every { of(manga, PageShape.STRIP) } returns ReadingMode.WEBTOON
        every { of(manga, PageShape.PAGES) } returns ReadingMode.RIGHT_TO_LEFT
    }

    private val loader = mockk<PageLoader>(relaxed = true)
    private val chapter = ReaderChapter(Chapter.create().copy(id = 1)).also { chapter ->
        chapter.pageLoader = loader
        chapter.state = ReaderChapter.State.Loaded(List(20) { ReaderPage(it) })
    }
    private val pages = chapter.pages!!

    @BeforeEach
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterEach
    fun close() {
        // It gives the chapter back on Main
        runBlocking { scope.coroutineContext.job.cancelAndJoin() }
        Dispatchers.resetMain()
    }

    private fun opening(size: PageSize = PageSize(800, 4000)) = FirstOpening(
        modes = modes,
        scope = scope,
        state = state,
        show = { shown += it },
        measure = { page ->
            synchronized(measured) { measured += page.index }
            size.takeIf { page.status == Page.State.Ready }
        },
        wait = 300.milliseconds,
    )

    private fun open(at: Int = 0) =
        state.update { it.copy(viewerChapters = ViewerChapters(chapter, null, null), currentPage = at + 1) }

    /** As the reader does, in a coroutine of its own that ends soon after. */
    private suspend fun FirstOpening.open(at: Int = 0, incognito: Boolean = false) =
        coroutineScope { opened(manga, chapter, at, incognito) }

    private suspend fun done() = scope.coroutineContext.job.children.toList().joinAll()

    @Test
    fun `pages on the device tell before the chapter opens, by no more than it takes`() = runBlocking<Unit> {
        pages.forEach { it.status = Page.State.Ready }
        opening().open()
        shown shouldBe listOf(ReadingMode.WEBTOON)
        kept shouldBe listOf(PageShape.STRIP)
        measured shouldBe listOf(1, 2, 3)
    }

    @Test
    fun `pages still to come don't hold the chapter up, and change the mode once`() = runBlocking<Unit> {
        val opening = opening()
        opening.open()
        shown shouldBe emptyList()
        open()
        listOf(0, 2, 1).forEach { pages[it].status = Page.State.Ready }
        delay(100.milliseconds)
        shown shouldBe emptyList()
        pages[4].status = Page.State.Ready
        done()
        pages.forEach { it.status = Page.State.Ready }
        opening.open()
        shown shouldBe listOf(ReadingMode.WEBTOON)
    }

    @Test
    fun `a reader that moved on keeps its mode, the next one has the right one`() = runBlocking<Unit> {
        opening().open()
        open(at = 4)
        pages.forEach { it.status = Page.State.Ready }
        done()
        shown shouldBe emptyList()
        kept shouldBe listOf(PageShape.STRIP)
    }

    @Test
    fun `another chapter by then keeps the mode too`() = runBlocking<Unit> {
        opening().open()
        val next = ReaderChapter(Chapter.create().copy(id = 2))
        state.update { it.copy(viewerChapters = ViewerChapters(next, chapter, null), currentPage = 1) }
        pages.forEach { it.status = Page.State.Ready }
        done()
        shown shouldBe emptyList()
    }

    @Test
    fun `incognito keeps nothing`() = runBlocking<Unit> {
        pages.forEach { it.status = Page.State.Ready }
        opening().open(incognito = true)
        shown shouldBe listOf(ReadingMode.WEBTOON)
        kept shouldBe emptyList()
    }

    @Test
    fun `slow storage doesn't hold the chapter up`() = runBlocking<Unit> {
        pages.forEach { it.status = Page.State.Ready }
        val opening = FirstOpening(modes, scope, state, { shown += it }, {
            delay(10.seconds)
            null
        }, 50.milliseconds)
        opening.open()
        shown shouldBe emptyList()
    }

    @Test
    fun `the chapter's file stays open while it's read, also for a reader closed at once`() = runBlocking<Unit> {
        chapter.ref()
        opening().open()
        chapter.unref()
        verify(exactly = 0) { loader.recycle() }
        scope.cancel()
        scope.coroutineContext.job.join()
        verify(exactly = 1) { loader.recycle() }
        opening().open()
        chapter.pageLoader shouldBe null
    }

    @Test
    fun `measured at once, the chapter is still loaded when the reader gets it`() {
        val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        val timer = Executors.newSingleThreadScheduledExecutor()
        // A thread that wakes up after what was posted to Main meanwhile
        val io = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                val _ = timer.schedule(block, 50, TimeUnit.MILLISECONDS)
            }
        }
        Dispatchers.setMain(main)
        val reader = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        // One page tells nothing, so nothing is kept and each opening measures
        chapter.state = ReaderChapter.State.Loaded(pages.take(1).onEach { it.status = Page.State.Ready })
        val opening = FirstOpening(modes, reader, state, { shown += it }, { PageSize(800, 1200) }, 5.seconds)
        runBlocking {
            // As ReaderViewModel.loadChapter
            reader.launch(io) {
                opening.opened(manga, chapter, at = 0, incognito = false)
                withContext(Dispatchers.Main) {
                    state.update {
                        val chapters = ViewerChapters(chapter, null, null)
                        chapters.ref()
                        it.copy(viewerChapters = chapters)
                    }
                }
            }.join()
            reader.coroutineContext.job.children.toList().joinAll()
        }
        verify(exactly = 0) { loader.recycle() }
        chapter.pages?.size shouldBe 1
        // The reader closes
        runBlocking(Dispatchers.Main) { state.value.viewerChapters!!.unref() }
        verify(exactly = 1) { loader.recycle() }
        main.close()
        val _ = timer.shutdownNow()
    }

    @Test
    fun `a strip's place as a page`() {
        AutomaticModeSwitch.pageAt(top(3, 0.2), pages = 10) shouldBe 3
        AutomaticModeSwitch.pageAt(top(3, 0.8), pages = 10) shouldBe 4
        AutomaticModeSwitch.pageAt(top(9, 0.8), pages = 10) shouldBe 9
    }

    private fun top(page: Int, offset: Double) = neiro.home.SavedPage.StripTop(page, offset)
}
