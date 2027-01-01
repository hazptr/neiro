package neiro.device

import android.graphics.Bitmap
import android.graphics.Color
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okio.Buffer
import java.io.Closeable
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The site of the test source (`Bookshelf`), on the phone itself: no connection is needed for it, and it goes on while the
 * app is dead. It has the series of `library.tachibk`. A page is of one colour, so the screen tells which one it is.
 */
class Site : Closeable {

    /** What was asked for, in order. */
    val asked = CopyOnWriteArrayList<String>()

    /** It hangs up on whoever asks. */
    @Volatile
    var isGone = false

    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                asked += if (isGone) "${request.target} (gone)" else request.target
                return if (isGone) HANGS_UP else answer(request.target.removePrefix("/").split('/'))
            }
        }
        start(PORT)
    }

    private fun answer(path: List<String>): MockResponse {
        val (series) = path
        val chapters = CHAPTERS[series] ?: return MockResponse(code = 404)
        return when {
            path.size == 1 -> lines(chapters.mapIndexed { index, name -> "/$series/${index + 1} $name" })
            path.last() == "cover.png" -> picture(Color.DKGRAY)
            path.size == 2 -> lines(PAGES.indices.map { "/$series/${path[1]}/${it + 1}.png" })
            else -> picture(PAGES[path.last().substringBefore('.').toInt() - 1])
        }
    }

    private fun lines(all: List<String>) = MockResponse(body = all.joinToString("\n"))

    private fun picture(color: Int): MockResponse {
        val body = Buffer()
        val bitmap = Bitmap.createBitmap(1080, 1600, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color)
        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, body.outputStream()))
        return MockResponse.Builder().setHeader("Content-Type", "image/png").body(body).build()
    }

    override fun close() = server.close()

    companion object {
        /** As in `Bookshelf`. */
        private const val PORT = 47110

        private val HANGS_UP = MockResponse.Builder().onRequestStart(SocketEffect.CloseSocket()).build()

        private val CHAPTERS = mapOf(
            "moby-dick" to listOf("Loomings", "The Carpet-Bag", "The Spouter-Inn", "The Counterpane"),
            "treasure-island" to listOf("The Old Sea-Dog", "Black Dog Appears", "The Black Spot", "The Sea-Chest"),
            "dracula" to listOf("Left Munich", "A Prisoner", "The Three Sisters", "The Last Morning"),
            "walden" to listOf("Economy", "Where I Lived", "Reading", "Sounds"),
        )

        /** The colours of a chapter's pages, in order. */
        val PAGES = listOf(Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW, Color.MAGENTA)
    }
}
