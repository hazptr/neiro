package eu.kanade.tachiyomi.ui.reader.loader

import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mihon.data.cache.ChapterCache
import okhttp3.Response
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class HttpPageLoaderTest {

    /** The pages asked for, in order; each download ends when its page is let go. */
    private val asked = CopyOnWriteArrayList<Int>()
    private val downloads = ConcurrentHashMap<Int, CompletableDeferred<Unit>>()

    private val source = mockk<HttpSource> {
        coEvery { getImage(any(), any()) } coAnswers {
            val index = (firstArg<Page>() as ReaderPage).index
            asked += index
            download(index).await()
            mockk<Response>()
        }
    }
    private val cache = mockk<ChapterCache>(relaxed = true) {
        coEvery { getPageList(any()) } returns List(40) { Page(url = "", imageUrl = "$it") }
        coEvery { getImageFile(any()) } returns null
        coEvery { isImageInCache(any()) } returns true
        coEvery { putImage(any(), any(), any()) } returns File("page")
    }
    private var streamsPages = false
    private val chapter = ReaderChapter(Chapter.create())
    private val scope = CoroutineScope(Dispatchers.IO)
    private val loader =
        HttpPageLoader(chapter, source, cache, mockk(relaxed = true), scope, { true }, { streamsPages }, { true })

    private fun download(index: Int) = downloads.computeIfAbsent(index) { CompletableDeferred() }

    private suspend fun open(): List<ReaderPage> {
        val pages = loader.getPages()
        chapter.state = ReaderChapter.State.Loaded(pages)
        return pages
    }

    private suspend fun ReaderPage.load() {
        val done = download(index).complete(Unit)
        done shouldBe true
        withTimeout(5.seconds) { statusFlow.first { it == Page.State.Ready } }
    }

    /** Until [count] pages were asked for. */
    private suspend fun asked(count: Int) {
        withTimeout(5.seconds) { while (asked.size < count) delay(1.milliseconds) }
    }

    /** The pages asked for once there are [count], and no more come. */
    @IgnorableReturnValue
    private suspend fun settled(count: Int): List<Int> {
        asked(count)
        delay(150.milliseconds)
        return asked.toList()
    }

    @AfterEach
    fun recycle() = loader.recycle()

    @Test
    fun `the page a chapter opens on loads alone, then five at once`() = runBlocking<Unit> {
        val pages = open()
        loader.onPageSelected(pages[0])
        settled(1) shouldBe listOf(0)
        pages[0].load()
        settled(6).sorted() shouldBe (0..5).toList()
    }

    @Test
    fun `the page a chapter opens on holds nothing up once it was turned`() = runBlocking<Unit> {
        val pages = open()
        loader.onPageSelected(pages[0])
        asked(1)
        loader.onPageSelected(pages[1])
        settled(5).sorted() shouldBe (0..4).toList()
    }

    @Test
    fun `every page loading can be read while it downloads, for a viewer that does`() = runBlocking<Unit> {
        streamsPages = true
        val pages = open()
        loader.onPageSelected(pages[0])
        settled(1)
        (pages[0].downloadStream != null) shouldBe true
        pages[0].load()
        settled(6)
        (1..5).all { pages[it].downloadStream != null } shouldBe true
        // Not a second copy of what is in the cache, nor of what waits
        pages[0].downloadStream shouldBe null
        pages[6].downloadStream shouldBe null
    }

    @Test
    fun `the standard viewer keeps no copy of a download`() = runBlocking<Unit> {
        val pages = open()
        loader.onPageSelected(pages[0])
        settled(1)
        pages[0].downloadStream shouldBe null
    }

    @Test
    fun `a slow page doesn't hold up those after it`() = runBlocking<Unit> {
        val pages = open()
        loader.onPageSelected(pages[0])
        asked(1)
        pages[0].load()
        asked(6)
        (2..9).forEach {
            pages[it].load()
            asked(5 + it)
        }
        settled(14).sorted() shouldBe (0..13).toList()
    }

    @Test
    fun `scrolling on doesn't start running downloads over`() = runBlocking<Unit> {
        val pages = open()
        loader.onPageSelected(pages[0])
        asked(1)
        pages[0].load()
        asked(6)
        for (index in 1..2) {
            loader.onPageSelected(pages[index])
            settled(6)
        }
        settled(6).sorted() shouldBe (0..5).toList()
    }

    @Test
    fun `a jump drops the downloads left behind`() = runBlocking<Unit> {
        val pages = open()
        loader.onPageSelected(pages[0])
        asked(1)
        pages[0].load()
        asked(6)
        loader.onPageSelected(pages[20])
        settled(11).drop(6).sorted() shouldBe (19..23).toList()
        withTimeout(5.seconds) { pages[1].statusFlow.first { it == Page.State.Queue } }
    }
}
