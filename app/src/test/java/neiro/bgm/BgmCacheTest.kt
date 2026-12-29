package neiro.bgm

import android.net.Uri
import android.os.ConditionVariable
import android.text.TextUtils
import android.util.Log
import android.util.SparseArray
import android.util.SparseBooleanArray
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.justRun
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkStatic
import io.mockk.unmockkConstructor
import io.mockk.unmockkStatic
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Collections
import java.util.TreeMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class BgmCacheTest {

    @TempDir
    lateinit var dir: File

    private lateinit var simpleCache: SimpleCache

    @BeforeEach
    fun setUp() {
        mockkStatic(Uri::class)
        every { Uri.parse(any()) } answers {
            val uri = firstArg<String>()
            mockk<Uri> { every { this@mockk.toString() } returns uri }
        }
        every { Uri.fromFile(any()) } answers {
            val path = firstArg<File>().path
            mockk<Uri> {
                every { this@mockk.path } returns path
                every { this@mockk.toString() } returns "file://$path"
            }
        }
        mockAndroidForSimpleCache()
        @Suppress("DEPRECATION")
        simpleCache = SimpleCache(dir, NoOpCacheEvictor())
    }

    @AfterEach
    fun tearDown() {
        simpleCache.release()
        unmockkConstructor(ConditionVariable::class, SparseArray::class, SparseBooleanArray::class)
        unmockkStatic(Uri::class, Log::class, TextUtils::class)
    }

    /** Serves [track] by range; the first fetch is held until [release], so the player opens while it runs. */
    private class RangeSource(private val track: ByteArray) : HttpSource() {
        override val name = "Test"
        override val lang = "en"
        override val supportsLatest = false
        override val baseUrl = "https://example.test"

        val ranges: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val firstFetchStarted = CountDownLatch(1)
        val release = CountDownLatch(1)

        override val client: OkHttpClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val range = chain.request().header("Range") ?: "bytes=0-"
                ranges += range
                if (ranges.size == 1) {
                    firstFetchStarted.countDown()
                    release.await(10, TimeUnit.SECONDS)
                }
                val (start, end) = range.removePrefix("bytes=").split("-")
                val from = start.toInt()
                val to = end.toIntOrNull() ?: track.lastIndex
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(206)
                    .message("Partial Content")
                    .header("Content-Range", "bytes $from-$to/${track.size}")
                    .header("Content-Type", "audio/mpeg; charset=binary")
                    .body(track.copyOfRange(from, to + 1).toResponseBody("audio/mpeg".toMediaType()))
                    .build()
            }
            .build()

        override suspend fun musicRequest(page: Page): Request =
            Request.Builder().url("https://cdn.example.test/${page.musicKey}.mp3").build()
    }

    @Test
    fun `a track the player opens while it is being warmed goes upstream once`() = runBlocking<Unit> {
        val bytes = ByteArray(1_455_174) { it.toByte() }
        val source = RangeSource(bytes)
        val cache = BgmCache(lazyOf(simpleCache))
        val track = BgmTrack.online(Page(musicKey = "theme"), source.id)!!

        val warm = async(Dispatchers.IO) { cache.warm(track, source) }
        source.firstFetchStarted.await(10, TimeUnit.SECONDS) shouldBe true

        val played = ByteArrayOutputStream()
        val player = thread {
            val dataSource = cache.dataSourceFactory(track, source).createDataSource()
            try {
                dataSource.open(
                    DataSpec.Builder()
                        .setUri(cache.streamUri(track))
                        .setKey(cache.keyOf(track.id))
                        .setFlags(DataSpec.FLAG_DONT_CACHE_IF_LENGTH_UNKNOWN)
                        .build(),
                )
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = dataSource.read(buffer, 0, buffer.size)
                    if (read == C.RESULT_END_OF_INPUT) break
                    played.write(buffer, 0, read)
                }
            } finally {
                dataSource.close()
            }
        }
        // Let the player either wait on the warm or fetch beside it
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (player.isAlive && player.state != Thread.State.WAITING && System.nanoTime() < deadline) {
            Thread.sleep(10)
        }
        source.release.countDown()
        warm.await()
        player.join(10_000)

        source.ranges.toList() shouldBe listOf("bytes=0-1048575", "bytes=1048576-")
        played.size() shouldBe bytes.size
        played.toByteArray().contentEquals(bytes) shouldBe true
    }

    @Test
    fun `the player gets what the server says of a track`() {
        val source = RangeSource(ByteArray(10)).apply { release.countDown() }
        val cache = BgmCache(lazyOf(simpleCache))
        val track = BgmTrack.online(Page(musicKey = "theme"), source.id)!!
        val dataSource = cache.dataSourceFactory(track, source).createDataSource()
        try {
            dataSource.open(DataSpec.Builder().setUri(cache.streamUri(track)).setKey(cache.keyOf(track.id)).build())
            dataSource.responseHeaders["Content-Type"] shouldBe listOf("audio/mpeg; charset=binary")
        } finally {
            dataSource.close()
        }
    }

    @Test
    fun `a page's preload hands its track to the loader scope instead of holding the page`() = runBlocking<Unit> {
        val bytes = ByteArray(1_455_174) { it.toByte() }
        val source = RangeSource(bytes)
        val cache = BgmCache(lazyOf(simpleCache))
        val audio =
            ChapterAudioSupport(mockk(), cache, ReaderPreferences(InMemoryPreferenceStore()), mockk(), mockk())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        audio.preload(scope, ReaderPage(0, musicKey = "theme"), source)

        // Returned with the fetch still held, so the page's job and the pages after it don't wait for the track
        source.firstFetchStarted.await(10, TimeUnit.SECONDS) shouldBe true
        scope.coroutineContext.job.children.count { it.isActive } shouldBe 1
        source.release.countDown()
        scope.coroutineContext.job.children.toList().joinAll()

        source.ranges.toList() shouldBe listOf("bytes=0-1048575")
        simpleCache.isCached(cache.keyOf("${source.id}/theme"), 0, 1_048_576) shouldBe true
        scope.cancel()
    }

    @Test
    fun `a download copies the whole track and tells its type`() = runBlocking<Unit> {
        val bytes = ByteArray(200_000) { it.toByte() }
        val source = RangeSource(bytes).apply { release.countDown() }
        val track = BgmTrack.online(Page(musicKey = "theme"), source.id)!!
        val saved = ByteArrayOutputStream()

        BgmCache(lazyOf(simpleCache)).copyTo(track, source, saved) shouldBe "audio/mpeg"

        saved.toByteArray().contentEquals(bytes) shouldBe true
    }

    @Test
    fun `stored bytes that turn out not to be music are fetched again, those of other failures are kept`() =
        runBlocking<Unit> {
            val source = RangeSource(ByteArray(1_455_174)).apply { release.countDown() }
            val cache = BgmCache(lazyOf(simpleCache))
            val track = BgmTrack.online(Page(musicKey = "theme"), source.id)!!
            cache.warm(track, source)

            cache.dropUnplayable(track.id, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)
            cache.dropUnplayable(track.id, PlaybackException.ERROR_CODE_DECODER_INIT_FAILED)
            cache.warm(track, source)
            source.ranges.size shouldBe 1

            cache.dropUnplayable(track.id, PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED)
            cache.warm(track, source)
            source.ranges.size shouldBe 2
        }

    /**
     * The few Android classes a real [SimpleCache] and its http reads use, so the test runs on Media3's own span
     * locking. Mocked constructors share one answer for all instances: there is one [SparseArray] (the key ids), and
     * the [SparseBooleanArray]s only track which ids were never stored, which an index that is never reloaded can
     * do without.
     */
    private fun mockAndroidForSimpleCache() {
        mockkStatic(Log::class)
        every { Log.isLoggable(any(), any()) } returns false
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.e(any(), any<String>()) } returns 0
        mockkStatic(TextUtils::class)
        every { TextUtils.isEmpty(any()) } answers { firstArg<CharSequence?>().isNullOrEmpty() }

        // It waits for its index to load on a thread it starts
        val initialized = CountDownLatch(1)
        mockkConstructor(ConditionVariable::class)
        every { anyConstructed<ConditionVariable>().open() } answers { initialized.countDown() }
        every { anyConstructed<ConditionVariable>().block() } answers { initialized.await() }

        val ids = TreeMap<Int, Any?>()
        mockkConstructor(SparseArray::class)
        every { anyConstructed<SparseArray<Any?>>().put(any(), any()) } answers { ids[firstArg()] = secondArg() }
        every { anyConstructed<SparseArray<Any?>>().get(any()) } answers { ids[firstArg()] }
        every { anyConstructed<SparseArray<Any?>>().remove(any()) } answers { ids -= firstArg<Int>() }
        every { anyConstructed<SparseArray<Any?>>().delete(any()) } answers { ids -= firstArg<Int>() }
        every { anyConstructed<SparseArray<Any?>>().clear() } answers { ids.clear() }
        every { anyConstructed<SparseArray<Any?>>().size() } answers { ids.size }
        every { anyConstructed<SparseArray<Any?>>().keyAt(any()) } answers { ids.keys.elementAt(firstArg()) }
        every { anyConstructed<SparseArray<Any?>>().valueAt(any()) } answers { ids.values.elementAt(firstArg()) }

        mockkConstructor(SparseBooleanArray::class)
        justRun { anyConstructed<SparseBooleanArray>().put(any(), any()) }
        every { anyConstructed<SparseBooleanArray>().get(any()) } returns false
        justRun { anyConstructed<SparseBooleanArray>().delete(any()) }
        justRun { anyConstructed<SparseBooleanArray>().clear() }
        every { anyConstructed<SparseBooleanArray>().size() } returns 0
    }
}
