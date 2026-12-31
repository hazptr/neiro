package neiro.details

import android.content.Context
import android.net.Uri
import eu.kanade.tachiyomi.network.NetworkHelper
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tachiyomi.core.common.util.system.ImageUtil
import java.io.File
import java.io.IOException
import java.io.InputStream

class SeriesPicturesTest {

    /** Never ends; more of it than the app has room for is a failure of its own. */
    private class Huge : InputStream() {
        private var given = 0L
        override fun read(): Int = 0
        override fun read(into: ByteArray, at: Int, most: Int): Int = most.also {
            given += it
            check(given < 100_000_000) { "All of it is read" }
        }
    }

    @Test
    fun `a banner given by its link is kept as that, so that a backup has it, once it loads`(@TempDir folder: File) {
        val link = "https://pictures.example/banner.png"
        var code = 200
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("")
                .body(byteArrayOf(1).toResponseBody()).build()
        }.build()
        mockkObject(ImageUtil)
        every { ImageUtil.findImageType(any<() -> InputStream>()) } returns ImageUtil.ImageType.PNG
        try {
            val context = mockk<Context> { every { cacheDir } returns folder }
            val network = mockk<NetworkHelper> { every { this@mockk.client } returns client }
            val pictures =
                SeriesPictures(context, mockk(), mockk(), mockk(), network, mockk(), mockk(), mockk(), TestScope())
            runBlocking { pictures.banner(PictureFrom.Web(link.toHttpUrl())) } shouldBe link
            code = 404
            val _ = shouldThrow<Exception> { runBlocking { pictures.banner(PictureFrom.Web(link.toHttpUrl())) } }
        } finally {
            unmockkObject(ImageUtil)
        }
    }

    @Test
    fun `a file too large for a picture is refused before it is read whole`(@TempDir folder: File) {
        val file = mockk<Uri>()
        val context = mockk<Context> {
            every { cacheDir } returns folder
            every { contentResolver.openInputStream(file) } returns Huge()
        }
        val pictures =
            SeriesPictures(context, mockk(), mockk(), mockk(), mockk(), mockk(), mockk(), mockk(), TestScope())
        val _ = shouldThrow<IOException> { runBlocking { pictures.cover(PictureFrom.Phone(file)) } }
    }
}
