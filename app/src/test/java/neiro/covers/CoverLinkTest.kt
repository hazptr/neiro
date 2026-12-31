package neiro.covers

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Test
import java.io.IOException

/** What a link gives as a series' cover, and what is refused before it takes the place of the one there. */
class CoverLinkTest {

    private val link = "https://pictures.example/cover.png".toHttpUrl()

    private var referer: String? = null

    private fun coverAt(code: Int = 200, body: ByteArray, isImage: Boolean = true): ByteArray = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            referer = chain.request().header("Referer")
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("")
                .body(body.toResponseBody())
                .build()
        }.build()
        client.coverAt(link) { isImage }
    }

    @Test
    fun `the whole picture comes through`() {
        coverAt(body = byteArrayOf(1, 2, 3)).toList() shouldBe listOf<Byte>(1, 2, 3)
        referer shouldBe "https://pictures.example/"
    }

    @Test
    fun `it is asked for the same way when it is shown again`() {
        var asked: Request? = null
        val client = Call.Factory { request -> mockk<Call>().also { asked = request } }
        val _ = client.asCoverAt().newCall(Request.Builder().url(link).header("Cache-Control", "no-store").build())
        asked!!.header("Referer") shouldBe "https://pictures.example/"
        asked.header("Cache-Control") shouldBe "no-store"
    }

    @Test
    fun `a page, an error and something far too large are refused`() {
        shouldThrow<IOException> { coverAt(body = "<html>".toByteArray(), isImage = false) }
        shouldThrow<Exception> { coverAt(code = 404, body = byteArrayOf(1)) }
        shouldThrow<IOException> { coverAt(body = ByteArray(33 * 1024 * 1024)) }
    }
}
