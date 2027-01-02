package neiro.home

import android.content.Context
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.online.HttpSource
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import mihon.data.cache.ChapterCache
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tachiyomi.domain.chapter.model.Chapter
import java.io.File
import java.io.IOException
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

class LoadAheadTest {

    @TempDir
    lateinit var dir: File

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cache by lazy {
        val context = mockk<Context> {
            every { cacheDir } returns File(dir, "cache")
            every { noBackupFilesDir } returns File(dir, "files")
        }
        ChapterCache(context, Json, scope)
    }
    private val start by lazy { ChapterStart(cache) }
    private val chapter = Chapter.create().copy(id = 1, mangaId = 1, url = "/c/1")
    private val images = mutableListOf<String>()
    private val source = mockk<HttpSource> {
        coEvery { getPageList(any()) } answers { List(8) { Page("/p/$it") } }
        coEvery { getImageUrl(any()) } answers { "https://example.org${firstArg<Page>().url}" }
        coEvery { getImage(any(), any()) } answers { image(firstArg()) }
    }

    private fun image(page: Page): Response {
        images += page.imageUrl!!.substringAfterLast('/')
        return Response.Builder()
            .request(Request.Builder().url(page.imageUrl!!).build())
            .protocol(Protocol.HTTP_1_1)
            .code(200)
            .message("OK")
            .body("image".toResponseBody())
            .build()
    }

    @AfterEach
    fun close() {
        val _ = AheadPages.take(1)
        scope.cancel()
    }

    @Test
    fun `only on an unmetered network, for what the source gives and the reader has not`() {
        val fine = LoadAhead.Conditions(
            unmetered = true,
            downloadedOnly = false,
            incognito = false,
            stored = false,
            sold = false,
        )
        fine.allow shouldBe true
        fine.copy(unmetered = false).allow shouldBe false
        fine.copy(downloadedOnly = true).allow shouldBe false
        fine.copy(incognito = true).allow shouldBe false
        fine.copy(stored = true).allow shouldBe false
        fine.copy(sold = true).allow shouldBe false
    }

    @Test
    fun `the first three pages, once`() = runBlocking<Unit> {
        repeat(2) { start.load(chapter, source, top = null) }
        images shouldBe listOf("0", "1", "2")
        coVerify(exactly = 1) { source.getPageList(any()) }
        cache.isImageInCache("https://example.org/p/0") shouldBe true
        // The reader has the addresses already asked for, and Mihon's cache no list that lasts an hour
        val pages = AheadPages.take(1)!!
        pages.map { it.imageUrl != null } shouldBe List(8) { it < 3 }
        cache.getPageList(chapter) shouldBe null
        AheadPages.take(1) shouldBe null
    }

    @Test
    fun `from where the chapter was left`() = runBlocking<Unit> {
        start.load(chapter.copy(lastPageRead = 4), source, top = 3)
        images shouldBe listOf("3", "4", "5")
        images.clear()
        start.load(chapter.copy(id = 2, lastPageRead = 30), source, top = null)
        // Past the end, the reader opens the last page
        images shouldBe listOf("7")
        val _ = AheadPages.take(2)
    }

    @Test
    fun `what the reader stored isn't asked for again`() = runBlocking<Unit> {
        cache.putPageList(chapter, List(3) { Page("/p/$it", "https://example.org/p/$it") })
        val _ = cache.putImage("https://example.org/p/0", image(Page("/p/0", "https://example.org/p/0")))
        images.clear()
        start.load(chapter, source, top = null)
        images shouldBe listOf("1", "2")
        coVerify(exactly = 0) { source.getPageList(any()) }
    }

    @Test
    fun `a failure isn't tried again`() = runBlocking<Unit> {
        coEvery { source.getPageList(any()) } throws IOException()
        repeat(2) { start.load(chapter, source, top = null) }
        coVerify(exactly = 1) { source.getPageList(any()) }
        AheadPages.take(1) shouldBe null
    }

    @Test
    fun `cancelled, it goes on from there the next time`() = runBlocking<Unit> {
        val reached = CompletableDeferred<Unit>()
        coEvery { source.getImage(match { it.url == "/p/1" }, any()) } coAnswers {
            reached.complete(Unit)
            CompletableDeferred<Response>().await()
        }
        val job = launch(Dispatchers.IO) { start.load(chapter, source, top = null) }
        reached.await()
        job.cancelAndJoin()
        start.isDone(1) shouldBe false
        coEvery { source.getImage(match { it.url == "/p/1" }, any()) } answers { image(firstArg()) }
        start.load(chapter, source, top = null)
        images shouldBe listOf("0", "1", "2")
        coVerify(exactly = 1) { source.getPageList(any()) }
    }

    @Test
    fun `an old list is not handed to the reader`() {
        val now = Clock.System.now()
        AheadPages.put(1, listOf(Page("/p/0")), now)
        AheadPages.take(2, now) shouldBe null
        AheadPages.peek(1, now + 4.minutes)?.size shouldBe 1
        AheadPages.take(1, now + 5.minutes) shouldBe null
        AheadPages.take(1, now) shouldBe null
    }
}
