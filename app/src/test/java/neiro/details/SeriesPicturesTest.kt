package neiro.details

import android.content.Context
import android.net.Uri
import com.sun.net.httpserver.HttpServer
import eu.kanade.tachiyomi.data.coil.ChapterThumbnailImage
import eu.kanade.tachiyomi.network.NetworkHelper
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import neiro.preview.Banner
import neiro.preview.NO_SOURCE
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tachiyomi.core.common.util.system.ImageUtil
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress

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

    private fun pictures(context: Context, network: NetworkHelper = mockk()) =
        SeriesPictures(context, mockk(), mockk(), mockk(), network, mockk(), mockk(), mockk(), mockk(), TestScope())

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
            val pictures = pictures(context, network)
            runBlocking { pictures.banner(PictureFrom.Web(link.toHttpUrl())) } shouldBe link
            code = 404
            val _ = shouldThrow<Exception> { runBlocking { pictures.banner(PictureFrom.Web(link.toHttpUrl())) } }
        } finally {
            unmockkObject(ImageUtil)
        }
    }

    @Test
    fun `a banner that a page can't load again by its link is kept as a file`(@TempDir folder: File) {
        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        var asked = 0
        server.createContext("/") {
            asked++
            it.sendResponseHeaders(200, 1)
            it.responseBody.use { body -> body.write(1) }
        }
        server.start()
        val address = "http://127.0.0.1:${server.address.port}/banner.png"
        val client = OkHttpClient()
        mockkObject(ImageUtil)
        mockkStatic(Uri::class)
        every { Uri.fromFile(any()) } answers {
            mockk { every { this@mockk.toString() } returns "file:${firstArg<File>().path}" }
        }
        every { ImageUtil.findImageType(any<() -> InputStream>()) } returns ImageUtil.ImageType.PNG
        try {
            val context = mockk<Context> {
                every { cacheDir } returns folder
                every { getExternalFilesDir(any()) } returns folder
            }
            val network = mockk<NetworkHelper> { every { this@mockk.client } returns client }
            val pictures = pictures(context, network)
            runBlocking { pictures.banner(PictureFrom.Web(address.toHttpUrl())) } shouldStartWith "file:"
            asked shouldBe 1

            // One a backup brings isn't asked for by the page or the editor
            val image = ChapterThumbnailImage(NO_SOURCE, address)
            val request = Request.Builder().url(address).build()
            shouldThrow<IOException> { Banner.callFactory(image, lazyOf(client)).value.newCall(request).execute() }
            runBlocking { pictures.picture(PictureFrom.at(address)!!) } shouldBe null
            asked shouldBe 1
        } finally {
            unmockkObject(ImageUtil)
            unmockkStatic(Uri::class)
            server.stop(0)
        }
    }

    @Test
    fun `a file too large for a picture is refused before it is read whole`(@TempDir folder: File) {
        val file = mockk<Uri>()
        val context = mockk<Context> {
            every { cacheDir } returns folder
            every { contentResolver.openInputStream(file) } returns Huge()
        }
        val pictures = pictures(context)
        val _ = shouldThrow<IOException> { runBlocking { pictures.cover(PictureFrom.Phone(file)) } }
    }
}
