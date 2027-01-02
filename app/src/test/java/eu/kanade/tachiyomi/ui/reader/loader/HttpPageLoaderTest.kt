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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import mihon.data.cache.ChapterCache
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import java.io.File
import java.io.IOException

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
    private var isOnWifi = true
    private var isBeingRead = true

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
        canLoadAhead = { isOnWifi },
        streamsPages = { streamsPages },
        dispatcher = StandardTestDispatcher(test.testScheduler),
    ) {
        meanwhile()
        isBeingRead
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

    private fun loadStart() {
        loader.loadStart()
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

    @Test
    fun `the next chapter's first ten load in order, and none twice once he comes`() = test.runTest {
        isBeingRead = false
        val pages = open()
        loadStart()
        asked shouldBe listOf(0)
        (0..7).forEach { pages[it].load() }
        asked shouldBe (0..9).toList()

        isBeingRead = true
        select(pages[0])
        asked shouldBe (0..12).toList()
    }

    @Test
    fun `no more of them once Wi-Fi is gone`() = test.runTest {
        isBeingRead = false
        val pages = open()
        loadStart()
        pages[0].load()
        isOnWifi = false
        (1..5).forEach { pages[it].load() }
        asked shouldBe (0..5).toList()
    }

    @Test
    fun `one of them that fails is asked for again when he comes to it, and no other before`() = test.runTest {
        isBeingRead = false
        val pages = open()
        loadStart()
        val _ = download(0).completeExceptionally(IOException())
        test.runCurrent()
        loadStart()
        asked shouldBe listOf(0)

        // As a viewer does near it
        downloads.clear()
        test.backgroundScope.launch { loader.loadPage(pages[0]) }
        test.runCurrent()
        pages[0].load()
        asked shouldBe listOf(0, 0)
    }

    @Test
    fun `and at a new address when the source gives those one by one, as they expire`() = test.runTest {
        coEvery { cache.getPageList(any()) } returns listOf(Page(url = ""))
        coEvery { source.getImageUrl(any()) } returnsMany listOf("old", "new")
        isBeingRead = false
        val pages = open()
        loadStart()
        val _ = download(0).completeExceptionally(IOException())
        test.runCurrent()

        downloads.clear()
        isBeingRead = true
        select(pages[0])
        pages[0].load()
        pages[0].imageUrl shouldBe "new"
    }

    @Test
    fun `a page asked for again the moment it fails loads again`() = test.runTest {
        val pages = open()
        select(pages[0])
        val asksAgain = launch(UnconfinedTestDispatcher(testScheduler)) {
            pages[0].statusFlow.first { it is Page.State.Error }
            select(pages[0])
        }
        val failed = downloads.remove(0)!!
        val _ = failed.completeExceptionally(IOException())
        test.runCurrent()
        asksAgain.join()
        asked shouldBe listOf(0, 0)
    }

    @Test
    fun `a page he has turned past isn't left without its image`() = test.runTest {
        val pages = open()
        select(pages[0])
        pages[0].load()
        val look = CompletableDeferred<Boolean>()
        coEvery { cache.isImageInCache("0") } coAnswers { look.await() }
        select(pages[0])
        select(pages[1])
        val _ = look.complete(false)
        test.runCurrent()
        pages[0].status shouldBe Page.State.Ready
    }
}
