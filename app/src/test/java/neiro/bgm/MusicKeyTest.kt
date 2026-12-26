package neiro.bgm

import android.content.Context
import android.net.Uri
import androidx.media3.datasource.DataSpec
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.online.HttpSource
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.test.runTest
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Test

class MusicKeyTest {

    private open class TestSource : HttpSource() {
        override val name = "Test"
        override val lang = "en"
        override val supportsLatest = false
        override val baseUrl = "https://example.test"
        override fun headersBuilder(): Headers.Builder = Headers.Builder().add("Referer", "$baseUrl/")
    }

    /** A source whose music needs a short-lived signed url, made anew for each request. */
    private class SigningSource : TestSource() {
        var signed = 0
        override suspend fun musicRequest(page: Page): Request {
            signed++
            return Request.Builder()
                .url("https://cdn.example.test/${page.musicKey}.mp3?sig=$signed")
                .headers(headers)
                .build()
        }
    }

    @Test
    fun `the default music request is a GET of the key with the source's headers`() = runTest {
        val request = TestSource().getMusicRequest(Page(musicKey = "https://example.test/a.mp3"))
        request.method shouldBe "GET"
        request.url.toString() shouldBe "https://example.test/a.mp3"
        request.header("Referer") shouldBe "https://example.test/"
    }

    @Test
    fun `pages of a source with one key are one track whatever their urls, those of another source are not`() {
        val first = BgmTrack.online(Page("/p/1", "https://example.test/1.jpg", "theme"), sourceId = 1)!!
        val second = BgmTrack.online(Page("/p/2", "https://example.test/2.jpg", "theme"), sourceId = 1)!!
        val other = BgmTrack.online(Page("/p/3", "https://example.test/3.jpg", "battle"), sourceId = 1)!!
        first shouldBe second
        other shouldNotBe first
        BgmTrack.online(Page("/p/4"), sourceId = 1) shouldBe null

        val cache = BgmCache(mockk<Context>(relaxed = true))
        cache.keyOf(first.id) shouldBe cache.keyOf(second.id)
        cache.keyOf(first.id) shouldNotBe cache.keyOf(other.id)

        val otherSource = BgmTrack.online(first.page!!, sourceId = 2)!!
        otherSource shouldNotBe first
        cache.keyOf(first.id) shouldNotBe cache.keyOf(otherSource.id)
    }

    @Test
    fun `each fetch builds a fresh request, while the track stays the same`() = runTest {
        val source = SigningSource()
        val page = Page(musicKey = "theme")
        val track = BgmTrack.online(page, source.id)!!
        val trackPage = track.page!!
        source.getMusicRequest(trackPage).url.toString() shouldBe "https://cdn.example.test/theme.mp3?sig=1"
        source.getMusicRequest(trackPage).url.toString() shouldBe "https://cdn.example.test/theme.mp3?sig=2"
        track.id shouldBe "${source.id}/theme"
    }

    @Test
    fun `the source's request reaches its client with its tags, and the DataSpec's range`() {
        val tag = Tag("media")
        val sourceRequest = Request.Builder()
            .url("https://cdn.example.test/theme.mp3?sig=1")
            .addHeader("Referer", "https://example.test/")
            .addHeader("Accept-Encoding", "gzip")
            .addHeader("Range", "bytes=0-")
            .tag(Tag::class.java, tag)
            .build()
        val sent = mutableListOf<Request>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                sent += chain.request()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(206)
                    .message("Partial Content")
                    .header("Content-Range", "bytes 100-109/1000")
                    .body(ByteArray(10).toResponseBody("audio/mpeg".toMediaType()))
                    .build()
            }
            .build()

        mockkStatic(Uri::class)
        try {
            every { Uri.parse(any()) } answers {
                val uri = firstArg<String>()
                mockk<Uri> { every { this@mockk.toString() } returns uri }
            }
            val dataSource = MusicDataSource(client) { sourceRequest }
            val dataSpec = DataSpec.Builder()
                .setUri("neiro-bgm:key")
                .setKey("key")
                .setPosition(100)
                .setLength(10)
                .build()
            try {
                dataSource.open(dataSpec) shouldBe 10L
            } finally {
                dataSource.close()
            }
        } finally {
            unmockkStatic(Uri::class)
        }

        val request = sent.single()
        request.tag(Tag::class.java) shouldBe tag
        request.url shouldBe sourceRequest.url
        request.headers("Range") shouldBe listOf("bytes=100-109")
        request.header("Referer") shouldBe "https://example.test/"
        request.headers("Accept-Encoding") shouldBe listOf("gzip")
    }

    @Test
    fun `Media3's headers go on top of the source's request, which wins except for Range`() {
        val body = """{"id":1}""".toRequestBody("application/json".toMediaType())
        val source = Request.Builder()
            .url("https://example.test/music")
            .addHeader("Cookie", "a=1")
            .addHeader("Cookie", "b=2")
            .addHeader("Accept-Encoding", "gzip")
            .post(body)
            .tag(Tag::class.java, Tag("post"))
            .build()
        val media3 = Request.Builder()
            .url("https://example.test/music")
            .addHeader("Range", "bytes=5-")
            .addHeader("Accept-Encoding", "identity")
            .addHeader("X-Media3", "1")
            .addHeader("Icy-MetaData", "1")
            .build()
        val merged = source.withMedia3Headers(media3)
        merged.method shouldBe "POST"
        merged.body shouldBe body
        merged.tag(Tag::class.java) shouldBe Tag("post")
        merged.headers("Cookie") shouldBe listOf("a=1", "b=2")
        merged.headers("Accept-Encoding") shouldBe listOf("gzip")
        merged.header("Range") shouldBe "bytes=5-"
        merged.header("X-Media3") shouldBe "1"
        merged.header("Icy-MetaData") shouldBe null
    }

    private data class Tag(val name: String)
}
