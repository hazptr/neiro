package neiro.covers

import android.content.Context
import coil3.ImageLoader
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import com.sun.net.httpserver.HttpServer
import eu.kanade.tachiyomi.data.cache.CoverCache
import eu.kanade.tachiyomi.data.coil.MangaCoverFetcher
import eu.kanade.tachiyomi.source.online.HttpSource
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.ints.shouldBeInRange
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Headers.Companion.headersOf
import okhttp3.OkHttpClient
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tachiyomi.domain.manga.model.Manga
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** [CoverLoading] with Mihon's fetcher and cache, against a server: `/<source>/<id>`. */
class CoverLoadingTest {

    @TempDir
    lateinit var dir: File

    private val threads = Executors.newCachedThreadPool()
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
    private val client = OkHttpClient()

    /** What was asked for, in order. */
    private val asked = ConcurrentLinkedQueue<Long>()
    private val running = ConcurrentHashMap<Long, AtomicInteger>()
    private val most = ConcurrentHashMap<Long, Int>()
    private val hangUntil = CountDownLatch(1)

    private val installed = ConcurrentHashMap<Long, HttpSource>()
    private lateinit var cache: CoverCache
    private var library = emptyList<Manga>()

    @BeforeEach
    fun setUp() {
        server.executor = threads
        server.createContext("/") { exchange ->
            val (source, id) = exchange.requestURI.path.trim('/').split('/').map(String::toLong)
            asked += id
            val now = running.computeIfAbsent(source) { AtomicInteger() }
            most.merge(source, now.incrementAndGet(), ::maxOf)
            if (source == HANGS) hangUntil.await() else Thread.sleep(10)
            val status = when {
                source == REFUSES -> 403
                source == WANTS_REFERER && exchange.requestHeaders.getFirst("Referer") != REFERER -> 403
                else -> 200
            }
            val body = (if (source == PAGE) "<html>" else "image $id").toByteArray()
            now.decrementAndGet()
            exchange.sendResponseHeaders(status, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        val context = mockk<Context>()
        every { context.getExternalFilesDir(any()) } answers { File(dir, firstArg<String>()).apply { mkdirs() } }
        cache = CoverCache(CoroutineScope(Dispatchers.Unconfined), context)
    }

    @AfterEach
    fun tearDown() {
        hangUntil.countDown()
        client.dispatcher.cancelAll()
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
        server.stop(0)
        threads.shutdownNow()
    }

    private fun series(source: Long, ids: LongRange) = ids.map { id ->
        Manga.create().copy(
            id = id,
            source = source,
            favoriteAt = Instant.fromEpochMilliseconds(1),
            thumbnailUrl = "http://127.0.0.1:${server.address.port}/$source/$id",
        )
    }

    private val loading = CoverLoading(
        library = { library },
        current = { id -> library.find { it.id == id } },
        coverCache = lazyCache(),
        fetch = ::fetch,
        isImage = { it.readText().startsWith("image") },
    )

    private fun lazyCache(): CoverCache = mockk {
        every { hasCustomCover(any()) } answers { cache.hasCustomCover(firstArg()) }
        every { getCoverFile(any()) } answers { cache.getCoverFile(firstArg()) }
    }

    private suspend fun fetch(manga: Manga) {
        val loader = mockk<ImageLoader> { every { diskCache } returns null }
        val fetcher = MangaCoverFetcher(
            url = manga.thumbnailUrl,
            isLibraryManga = manga.favorite,
            options = Options(mockk<Context>()),
            coverFileLazy = lazy { cache.getCoverFile(manga.thumbnailUrl) },
            customCoverFileLazy = lazy { cache.getCustomCoverFile(manga.id) },
            diskCacheKeyLazy = lazy { manga.thumbnailUrl!! },
            getSource = { installed[manga.source] },
            callFactoryLazy = lazy { client },
            imageLoader = loader,
        )
        (fetcher.fetch() as SourceFetchResult).source.close()
    }

    private fun run(sources: Set<Long>? = null, attempt: Int = 0) =
        runBlocking(Dispatchers.IO) { withTimeout(30.seconds) { loading.run(sources, attempt) } }

    private fun stored() = library.filter { cache.getCoverFile(it.thumbnailUrl)!!.exists() }.map { it.id }

    @Test
    fun `covers are stored, and a second run asks for nothing`() {
        library = series(1, 1L..20L) + series(2, 21L..40L)
        run()
        stored() shouldContainExactlyInAnyOrder (1L..40L).toList()
        cache.getCoverFile(library[0].thumbnailUrl)!!.readText() shouldBe "image 1"
        asked.toList() shouldContainExactlyInAnyOrder (1L..40L).toList()
        asked.clear()
        run()
        asked.shouldBeEmpty()
    }

    @Test
    fun `stored and custom covers are left out`() {
        library = series(1, 1L..4L)
        cache.getCoverFile(library[0].thumbnailUrl)!!.writeText("image kept")
        cache.setCustomCoverToCache(library[1], "image own".byteInputStream())
        run()
        asked.toList() shouldContainExactlyInAnyOrder listOf(3L, 4L)
        cache.getCoverFile(library[0].thumbnailUrl)!!.readText() shouldBe "image kept"
    }

    @Test
    fun `stopped half way, the next run does the rest`() {
        library = series(1, 1L..60L)
        runBlocking(Dispatchers.IO) {
            val job = launch { loading.run(null) }
            withTimeout(10.seconds) { while (stored().size < 20) delay(1.milliseconds) }
            job.cancelAndJoin()
        }
        val first = stored()
        first.size shouldBeInRange 20..59
        asked.clear()
        run(attempt = 1)
        stored() shouldContainExactlyInAnyOrder (1L..60L).toList()
        asked.toList() shouldContainExactlyInAnyOrder (1L..60L) - first.toSet()
    }

    @Test
    fun `a source that hangs holds up no other`() {
        library = series(HANGS, 1L..20L) + series(1, 21L..30L) + series(2, 31L..40L)
        runBlocking(Dispatchers.IO) {
            val job = launch { loading.run(null) }
            withTimeout(10.seconds) { while (stored().size < 20) delay(5.milliseconds) }
            job.cancelAndJoin()
        }
        stored() shouldContainExactlyInAnyOrder (21L..40L).toList()
        asked.count { it <= 20 } shouldBe 2
    }

    @Test
    fun `a source gets two requests at a time`() {
        library = series(1, 1L..30L) + series(2, 31L..60L)
        run()
        most shouldBe mapOf(1L to 2, 2L to 2)
    }

    @Test
    fun `a source that refuses is left alone, and no cover is asked for twice in a run`() {
        library = series(REFUSES, 1L..50L) + series(1, 51L..60L)
        run()
        stored() shouldContainExactlyInAnyOrder (51L..60L).toList()
        val refused = asked.filter { it <= 50 }
        // One more may be under way
        refused.size shouldBeInRange 5..6
        refused.distinct() shouldBe refused
    }

    @Test
    fun `work that keeps being ended stops for good`() {
        library = series(1, 1L..3L)
        run(attempt = CoverLoading.MAX_ATTEMPTS)
        asked.shouldBeEmpty()
        run(attempt = CoverLoading.MAX_ATTEMPTS - 1)
        asked.size shouldBe 3
    }

    @Test
    fun `a page in place of the picture isn't kept`() {
        library = series(PAGE, 1L..2L)
        run()
        asked.size shouldBe 2
        stored().shouldBeEmpty()
    }

    @Test
    fun `covers that need their source come once it is installed`() {
        library = series(WANTS_REFERER, 1L..3L) + series(REFUSES, 4L..6L)
        val arrivals = Arrivals()
        arrivals.of(setOf(0)).shouldBeEmpty()
        run()
        stored().shouldBeEmpty()
        asked.clear()

        installed[WANTS_REFERER] = mockk {
            every { headers } returns headersOf("Referer", REFERER)
            every { client } returns this@CoverLoadingTest.client
        }
        val new = arrivals.of(setOf(0, WANTS_REFERER))
        new shouldBe setOf(WANTS_REFERER)
        run(new)
        stored() shouldContainExactlyInAnyOrder listOf(1L, 2L, 3L)
        asked.toList() shouldContainExactlyInAnyOrder listOf(1L, 2L, 3L)
        // An update of the extension brings nothing new
        arrivals.of(setOf(0, WANTS_REFERER)).shouldBeEmpty()
    }

    @Test
    fun `a series taken out of the library meanwhile is skipped`() {
        val gone = series(1, 1L..1L).single()
        val done = CompletableDeferred<Unit>()
        val loading = CoverLoading(
            library = { listOf(gone) },
            current = { gone.copy(favoriteAt = null).also { done.complete(Unit) } },
            coverCache = cache,
            fetch = ::fetch,
            isImage = { true },
        )
        runBlocking { loading.run(null) }
        done.isCompleted shouldBe true
        asked.shouldBeEmpty()
    }

    private companion object {
        const val HANGS = 91L
        const val REFUSES = 92L
        const val WANTS_REFERER = 93L
        const val PAGE = 94L
        const val REFERER = "https://example.org/"
    }
}
