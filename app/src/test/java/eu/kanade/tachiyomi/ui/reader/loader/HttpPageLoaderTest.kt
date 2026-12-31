package eu.kanade.tachiyomi.ui.reader.loader

import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import mihon.data.cache.ChapterCache
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import java.io.File

/** All on the test's own thread: [runCurrent] returns once nothing goes on before a download ends. */
@OptIn(ExperimentalCoroutinesApi::class)
class HttpPageLoaderTest {

    /** The pages asked for, in order; each download ends when its page is let go. */
    private val asked = ArrayList<Int>()
    private val downloads = HashMap<Int, CompletableDeferred<Unit>>()

    private val source = mockk<HttpSource> {
        coEvery { getImage(any(), any()) } coAnswers {
            val index = (firstArg<Page>() as ReaderPage).index
            asked += index
            download(index).await()
            mockk()
        }
    }
    private val cache = mockk<ChapterCache>(relaxed = true) {
        coEvery { getPageList(any()) } returns List(40) { Page(url = "", imageUrl = "$it") }
        coEvery { getImageFile(any()) } returns null
        coEvery { isImageInCache(any()) } returns true
        coEvery { putImage(any(), any(), any()) } returns File("page")
    }
    private var streamsPages = false

    /** What happens while the loader is about to start another page. */
    private var meanwhile: () -> Unit = {}
    private val chapter = ReaderChapter(Chapter.create())
    private val test = TestScope(StandardTestDispatcher())
    private val loader = HttpPageLoader(
        chapter,
        source,
        cache,
        mockk(relaxed = true),
        test.backgroundScope,
        canLoadAhead = { true },
        streamsPages = { streamsPages },
        dispatcher = StandardTestDispatcher(test.testScheduler),
    ) {
        meanwhile()
        true
    }

    private fun download(index: Int) = downloads.getOrPut(index) { CompletableDeferred() }

    private suspend fun open(): List<ReaderPage> {
        val pages = loader.getPages()
        chapter.state = ReaderChapter.State.Loaded(pages)
        return pages
    }

    private fun select(page: ReaderPage) {
        loader.onPageSelected(page)
        test.runCurrent()
    }

    private fun ReaderPage.load() {
        download(index).complete(Unit) shouldBe true
        test.runCurrent()
        status shouldBe Page.State.Ready
    }

    @AfterEach
    fun recycle() = loader.recycle()

    @Test
    fun `the page a chapter opens on loads alone, then five at once`() = test.runTest {
        val pages = open()
        select(pages[0])
        asked shouldBe listOf(0)
        pages[0].load()
        asked shouldBe (0..5).toList()
    }

    @Test
    fun `the page a chapter opens on holds nothing up once it was turned`() = test.runTest {
        val pages = open()
        select(pages[0])
        select(pages[1])
        asked shouldBe (0..4).toList()
    }

    @Test
    fun `every page loading can be read while it downloads, for a viewer that does`() = test.runTest {
        streamsPages = true
        val pages = open()
        select(pages[0])
        (pages[0].downloadStream != null) shouldBe true
        pages[0].load()
        (1..5).all { pages[it].downloadStream != null } shouldBe true
    }

    @Test
    fun `a slow page doesn't hold up those after it`() = test.runTest {
        val pages = open()
        select(pages[0])
        pages[0].load()
        (2..9).forEach { pages[it].load() }
        asked shouldBe (0..13).toList()
    }

    @Test
    fun `scrolling on doesn't start running downloads over`() = test.runTest {
        val pages = open()
        select(pages[0])
        pages[0].load()
        select(pages[1])
        select(pages[2])
        asked shouldBe (0..5).toList()
    }

    @Test
    fun `a jump drops the downloads left behind`() = test.runTest {
        val pages = open()
        select(pages[0])
        pages[0].load()
        select(pages[20])
        asked.drop(6).sorted() shouldBe (19..23).toList()
        (1..5).forEach { pages[it].status shouldBe Page.State.Queue }
    }

    @Test
    fun `and starts none there, also when it comes just before the next one starts`() = test.runTest {
        val pages = open()
        select(pages[0])
        pages[0].load()
        meanwhile = {
            meanwhile = {}
            select(pages[20])
        }
        pages[1].load()
        asked.drop(6).sorted() shouldBe (19..23).toList()
    }
}
