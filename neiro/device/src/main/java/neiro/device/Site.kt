package neiro.device

import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.graphics.createBitmap
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockResponseBody
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okio.Buffer
import okio.BufferedSink
import okio.ByteString
import java.io.Closeable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

/**
 * The site of the test source (`Bookshelf`), on the phone itself: no connection is needed for it, and it goes on while the
 * app is dead. It has the series of `library.tachibk`. Its pages are rulers, so the screen tells which one it is.
 */
class Site : Closeable {

    /** What was asked for, in order. */
    val asked = CopyOnWriteArrayList<String>()

    /** It hangs up on whoever asks. */
    @Volatile
    var isGone = false

    /** The pages it gave whole, in order. */
    val given = CopyOnWriteArrayList<String>()

    @Volatile
    private var share = Share(Int.MAX_VALUE)

    /** How many pages are half way, and stay there. */
    val halfWay get() = share.halfWay.get()

    /** From now on it gives so many [pages] whole, and only the first half of each after them. Those that are half way end. */
    fun give(pages: Int) {
        val before = share
        share = Share(pages)
        before.isOver.countDown()
    }

    /** Each made once: some phones end a process that is busy for long, and packing a picture is most of the work here. */
    private val pages = ConcurrentHashMap<Int, ByteString>()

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

            path.last() == "cover.png" -> picture(png(createBitmap(300, 450).apply { eraseColor(Color.DKGRAY) }))

            path.size == 2 -> lines(
                (
                    1..if (series in
                        STRIPS
                    ) {
                        STRIP_PAGES
                    } else {
                        PAGES
                    }
                    ).map { "/$series/${path[1]}/$it.png" },
            )

            else -> {
                val page = pages.computeIfAbsent(path.last().substringBefore('.').toInt()) { png(Ruler.page(it)) }
                val share = share
                if (share.left.getAndDecrement() > 0) {
                    given += path.joinToString("/")
                    picture(page)
                } else {
                    MockResponse.Builder().setHeader("Content-Type", "image/png").body(Half(page, share))
                        .onResponseEnd(SocketEffect.CloseSocket()).build()
                }
            }
        }
    }

    private fun lines(all: List<String>) = MockResponse(body = all.joinToString("\n"))

    private fun picture(png: ByteString) =
        MockResponse.Builder().setHeader("Content-Type", "image/png").body(Buffer().write(png)).build()

    private fun png(bitmap: Bitmap): ByteString {
        val packed = Buffer()
        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, packed.outputStream()))
        return packed.readByteString()
    }

    override fun close() {
        give(0)
        server.close()
    }

    private class Share(pages: Int) {
        val left = AtomicInteger(pages)
        val halfWay = AtomicInteger()
        val isOver = CountDownLatch(1)
    }

    /** As a connection that is lost in the middle of a [page]. */
    private class Half(private val page: ByteString, private val share: Share) : MockResponseBody {
        override val contentLength = page.size.toLong()

        override fun writeTo(sink: BufferedSink) {
            sink.write(page, 0, page.size / 2).flush()
            share.halfWay.incrementAndGet()
            share.isOver.await()
        }
    }

    companion object {
        /** As in `Bookshelf`. */
        private const val PORT = 47110

        private val HANGS_UP = MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build()

        private val CHAPTERS = mapOf(
            "moby-dick" to listOf("Loomings", "The Carpet-Bag", "The Spouter-Inn", "The Counterpane"),
            "treasure-island" to listOf("The Old Sea-Dog", "Black Dog Appears", "The Black Spot", "The Sea-Chest"),
            "dracula" to listOf("Left Munich", "A Prisoner", "The Three Sisters", "The Last Morning"),
            "walden" to listOf("Economy", "Where I Lived", "Reading", "Sounds"),
        )

        private val STRIPS = setOf("treasure-island", "walden")

        /** In each chapter. */
        const val PAGES = 8

        /** In each chapter of a strip: more than a few flings go through. */
        const val STRIP_PAGES = 20
    }
}
