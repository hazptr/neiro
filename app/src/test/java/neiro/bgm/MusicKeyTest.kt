package neiro.bgm

import androidx.media3.datasource.DataSpec
import eu.kanade.tachiyomi.data.cache.BgmCache
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.online.HttpSource
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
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
    fun `pages with one key are one track whatever their urls, and the key is the cache key`() {
        val first = BgmTrack.online(Page("/p/1", "https://example.test/1.jpg", "theme"))!!
        val second = BgmTrack.online(Page("/p/2", "https://example.test/2.jpg", "theme"))!!
        val other = BgmTrack.online(Page("/p/3", "https://example.test/3.jpg", "battle"))!!
        first shouldBe second
        first.id shouldBe "theme"
        other shouldNotBe first
        BgmTrack.online(Page("/p/4")) shouldBe null

        val cache = BgmCache(mockk(relaxed = true))
        cache.keyOf(first.id) shouldBe cache.keyOf(second.id)
        cache.keyOf(first.id) shouldNotBe cache.keyOf(other.id)
    }

    @Test
    fun `each fetch builds a fresh request, while the cache key stays the music key`() = runTest {
        val source = SigningSource()
        val page = Page(musicKey = "theme")
        val track = BgmTrack.online(page)!!
        val trackPage = track.page!!
        val first = MusicFetch.of(source.getMusicRequest(trackPage))
        val second = MusicFetch.of(source.getMusicRequest(trackPage))
        first.url shouldBe "https://cdn.example.test/theme.mp3?sig=1"
        second.url shouldBe "https://cdn.example.test/theme.mp3?sig=2"
        first.headers shouldBe mapOf("Referer" to "https://example.test/")
        track.id shouldBe "theme"
    }

    @Test
    fun `a request's method, body and headers carry over to the fetch`() {
        val request = Request.Builder()
            .url("https://example.test/music")
            .addHeader("Cookie", "a=1")
            .addHeader("Cookie", "b=2")
            .addHeader("X-Token", "t")
            .post("""{"id":1}""".toRequestBody("application/json".toMediaType()))
            .build()
        val fetch = MusicFetch.of(request)
        fetch.method shouldBe DataSpec.HTTP_METHOD_POST
        fetch.body!!.decodeToString() shouldBe """{"id":1}"""
        fetch.headers shouldBe mapOf(
            "Content-Type" to "application/json; charset=utf-8",
            "Cookie" to "a=1; b=2",
            "X-Token" to "t",
        )
    }
}
