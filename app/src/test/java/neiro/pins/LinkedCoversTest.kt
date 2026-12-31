package neiro.pins

import com.sun.net.httpserver.HttpServer
import eu.kanade.domain.manga.interactor.UpdateManga
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.source.online.HttpSource
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.mockk.clearMocks
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZoneContext
import neiro.covers.LinkedCoversWorker
import neiro.details.Edit
import neiro.details.GoneCovers
import neiro.details.LinkedCovers
import neiro.details.Origin
import neiro.details.OwnCover
import neiro.details.PictureFrom
import neiro.details.SeriesEditBackup
import neiro.details.SeriesPictures
import okhttp3.CookieJar
import okhttp3.Headers.Companion.headersOf
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import tachiyomi.core.common.util.system.ImageUtil
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.manga.interactor.FetchInterval
import tachiyomi.domain.manga.interactor.GetManga
import java.io.File
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.UnknownHostException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/** The covers a user gave by their link: with the edits, in a backup, and loaded from there again after a restore. */
@ExtendWith(PinnedApp.Phone::class)
class LinkedCoversTest {

    private val asked = CopyOnWriteArrayList<Request>()
    private var isOnline = true
    private var code = 200
    private var codeOf: (Request) -> Int = { code }
    private var body: (Request) -> ByteArray = { "picture at ${it.url.encodedPath}".toByteArray() }

    /** One in the user's own network. */
    private val router = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
    private val atRouter = CopyOnWriteArrayList<String>()
    private val cookies = mockk<CookieJar>(relaxed = true)

    /** What happens while a cover loads. */
    private var meanwhile: suspend () -> Unit = {}
    private val running = AtomicInteger()
    private val most = AtomicInteger()

    private val web = OkHttpClient.Builder().cookieJar(cookies).addInterceptor { chain ->
        val request = chain.request()
        if (request.url.host == "127.0.0.1") return@addInterceptor chain.proceed(request)
        if (!isOnline) throw UnknownHostException(request.url.host)
        asked += request
        most.accumulateAndGet(running.incrementAndGet(), ::maxOf)
        try {
            runBlocking { meanwhile() }
        } finally {
            running.decrementAndGet()
        }
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(codeOf(request)).message("")
            .body(body(request).toResponseBody()).build()
    }.build()

    @BeforeEach
    fun setUp() {
        mockkObject(ImageUtil, LinkedCoversWorker.Companion)
        every { ImageUtil.findImageType(any<() -> InputStream>()) } returns ImageUtil.ImageType.PNG
        every { LinkedCoversWorker.start(any()) } returns Unit
        every { LinkedCoversWorker.startSoon(any()) } returns Unit
        router.createContext("/") {
            atRouter += it.requestURI.path
            it.sendResponseHeaders(200, 1)
            it.responseBody.use { body -> body.write(1) }
        }
        router.start()
    }

    @AfterEach
    fun tearDown() {
        unmockkObject(ImageUtil, LinkedCoversWorker.Companion)
        router.stop(0)
    }

    private fun PinnedApp.pictures() = SeriesPictures(
        context,
        now.covers,
        GetManga(now.mangas),
        UpdateManga(
            now.mangas,
            FetchInterval(GetChaptersByMangaId(now.chapters)),
            timeZoneContext = TimeZoneContext.System,
        ),
        mockk<NetworkHelper> { every { client } returns web },
        now.sourceManager,
        data.edits,
        mockk<TrackerManager> {
            every { komga.id } returns KOMGA
            every { kavita.id } returns 8
            every { suwayomi.id } returns 9
        },
        GoneCovers(now.store),
        now.scope,
    )

    private fun PinnedApp.linked() = LinkedCovers(data.edits, pictures(), now.covers, GoneCovers(now.store), now.scope)

    /** Gives the series [id] a cover [from] somewhere, as the editor does. */
    private suspend fun PinnedApp.give(id: Long, link: String?, text: String = "given", from: Origin? = null) {
        val pictures = pictures()
        pictures.setCover(
            id,
            OwnCover(
                File(context.cacheDir, text).apply {
                    writeText(text)
                },
                from,
                link,
            ),
            waiting = null,
        )
        val _ = pictures.coverNow(id).await()
    }

    private suspend fun PinnedApp.reset(id: Long) {
        val pictures = pictures()
        pictures.setCover(id, null, waiting = null)
        val _ = pictures.coverNow(id).await()
    }

    private fun PinnedApp.shown(id: Long) = now.covers.getCustomCoverFile(id).takeIf { it.exists() }?.readText()

    private suspend fun PinnedApp.link(id: Long) = data.edits.cover(id)?.value

    private suspend fun PinnedApp.restore(vararg backups: BackupManga) =
        SeriesEditBackup(data.edits, now.covers, GoneCovers(now.store)).restore(backups.toList())

    private suspend fun PinnedApp.backup(id: Long) = BackupManga(now.manga(id).source, now.manga(id).url)
        .also {
            SeriesEditBackup(data.edits, now.covers, GoneCovers(now.store)).fill(listOf(now.manga(id)), listOf(it))
        }

    /** The app on another phone, with the series but neither its edits nor covers. */
    private suspend fun PinnedApp.onAnotherPhone() {
        now.covers.deleteCustomCover(OLD)
        data.exec("DELETE FROM neiro_series_edit")
        asked.clear()
    }

    private suspend fun PinnedApp.prepare() {
        asked.clear()
        source(OLD_SOURCE, "Northwind")
        source(NEW_SOURCE, "Moonrise")
        series(OLD, OLD_SOURCE)
        series(NEW, NEW_SOURCE, isInLibrary = false)
    }

    @Test
    fun `a backup has the link, and the cover comes back from there once, one of a file doesn't`() = pinned {
        prepare()
        give(OLD, LINK, from = Origin.tracker(2))
        val backup = backup(OLD)
        give(OLD, link = null)
        backup(OLD).neiroEdits shouldBe if (isRetitled) backup.neiroEdits!!.withoutCover() else null

        onAnotherPhone()
        restore(backup)
        shown(OLD) shouldBe null
        val before = now.manga(OLD).coverLastModified
        linked().isAnyMissing() shouldBe true
        linked().load() shouldBe true
        shown(OLD) shouldBe "picture at /cover.png"
        data.edits.cover(OLD) shouldBe Edit(LINK, Origin.tracker(2))
        (now.manga(OLD).coverLastModified == before) shouldBe false
        asked.map { "${it.url}" } shouldBe listOf(LINK)
        // It is no other cover to the next backup, and nothing is asked again
        backup(OLD).neiroEdits shouldBe backup.neiroEdits
        linked().load() shouldBe true
        linked().isAnyMissing() shouldBe false
        asked.size shouldBe 1
    }

    @Test
    fun `offline it waits, also over a restart`() = pinned {
        prepare()
        give(OLD, LINK)
        val backup = backup(OLD)
        onAnotherPhone()
        restore(backup)
        isOnline = false
        linked().load() shouldBe false
        shown(OLD) shouldBe null
        restart()
        isOnline = true
        for (busy in listOf(429, 503)) {
            code = busy
            withClue(busy) { linked().load() shouldBe false }
        }
        // Refused: not waited for, but asked again by the next start
        code = 403
        linked().load() shouldBe true
        link(OLD) shouldBe LINK
        shown(OLD) shouldBe null
        code = 200
        linked().load() shouldBe true
        shown(OLD) shouldBe "picture at /cover.png"
    }

    @Test
    fun `a cover that is gone is only asked for again after a restore, or once he gives it`() {
        val ways = mapOf<String, suspend PinnedApp.(BackupManga) -> Unit>(
            "restore" to { restore(it) },
            "Undo" to {
                val pictures = pictures()
                pictures.setCover(OLD, null, waiting = Edit(LINK))
                val _ = pictures.coverNow(OLD).await()
            },
            // Later out of the library and back
            "given" to {
                give(OLD, LINK)
                now.covers.deleteCustomCover(OLD)
            },
        )
        val answers = mapOf<String, () -> Unit>(
            "404" to { code = 404 },
            "410" to { code = 410 },
            "a page" to { every { ImageUtil.findImageType(any<() -> InputStream>()) } returns null },
            "too large" to { body = { ByteArray(9 * 1024 * 1024) } },
        )
        for ((answer, gone) in answers) {
            for ((way, again) in ways) {
                pinned {
                    prepare()
                    give(OLD, LINK)
                    val backup = backup(OLD)
                    onAnotherPhone()
                    restore(backup)
                    gone()
                    withClue("$answer, $way") {
                        repeat(3) {
                            linked().load() shouldBe true
                            restart()
                            linked().isAnyMissing() shouldBe false
                        }
                        asked.size shouldBe 1
                        link(OLD) shouldBe LINK

                        code = 200
                        body = { "back".toByteArray() }
                        every { ImageUtil.findImageType(any<() -> InputStream>()) } returns ImageUtil.ImageType.PNG
                        again(backup)
                        linked().load() shouldBe true
                        shown(OLD) shouldBe "back"
                    }
                }
            }
        }
    }

    @Test
    fun `covers that are gone or refused don't keep the others of their site away for good`() {
        // By how many there are of those first, and in how many starts of the app the others have to be there
        for ((answer, bad, starts) in listOf(Triple(404, 40, 1), Triple(403, 6, 30), Triple(503, 6, 30))) {
            pinned {
                prepare()
                val ids = List(bad + 10) { 11L + it }
                val there = ids.drop(bad)
                ids.forEach { id ->
                    series(id, OLD_SOURCE)
                    data.edits.change(id) { it.copy(cover = Edit("https://pictures.example/$id")) }
                }
                codeOf = { if (it.url.encodedPath.drop(1).toLong() in there) 200 else answer }
                repeat(starts) { linked().load() shouldBe (answer != 503) }
                withClue(answer) { there.filter { shown(it) == null }.shouldBeEmpty() }
            }
        }
    }

    @Test
    fun `a source that arrives has only covers loaded that wait for its login`() = pinned {
        prepare()
        val server = ownServer()
        coEvery { now.sourceManager.getOnlineSources() } returns listOf(server)
        suspend fun starts(new: Long): Boolean {
            clearMocks(LinkedCoversWorker, answers = false)
            linked().onSources(context, setOf(new)).join()
            verify(exactly = 0) { LinkedCoversWorker.start(any()) }
            return runCatching { verify { LinkedCoversWorker.startSoon(any()) } }.isSuccess
        }
        data.edits.change(OLD) { it.copy(cover = Edit(LINK)) }
        starts(OLD_SOURCE) shouldBe false
        data.edits.change(OLD) { it.copy(cover = Edit("$SERVER/thumbnail", Origin.tracker(KOMGA))) }
        starts(NEW_SOURCE) shouldBe false
        starts(OLD_SOURCE) shouldBe true
        now.covers.setCustomCoverToCache(now.manga(OLD), "there".byteInputStream())
        starts(OLD_SOURCE) shouldBe false
    }

    @Test
    fun `an address in his own network that a backup brings isn't asked, and no site gets cookies for one`() = pinned {
        prepare()
        atRouter.clear()
        clearMocks(cookies)
        val address = "http://127.0.0.1:${router.address.port}/restart"
        for (from in listOf(null, Origin.tracker(2), Origin.tracker(KOMGA))) {
            onAnotherPhone()
            data.edits.change(OLD) { it.copy(cover = Edit(address, from)) }
            linked().load() shouldBe true
            shown(OLD) shouldBe null
        }
        atRouter.shouldBeEmpty()
        verify(exactly = 0) { cookies.loadForRequest(any()) }

        // The one he gives himself is
        val _ = pictures().cover(PictureFrom.Web(address.toHttpUrl()))
        atRouter shouldBe listOf("/restart")
        verify(exactly = 1) { cookies.loadForRequest(any()) }
    }

    @Test
    fun `a cover given before the restore or while it loads stays, and so does the source's after a reset`() {
        val changes = listOf<Pair<String?, suspend PinnedApp.() -> Unit>>(
            "mine" to { give(OLD, link = null, text = "mine") },
            "other" to { give(OLD, "https://pictures.example/other.png", text = "other") },
            null to { reset(OLD) },
        )
        for ((cover, change) in changes) {
            pinned {
                prepare()
                give(OLD, LINK)
                val backup = backup(OLD)
                onAnotherPhone()
                restore(backup)
                meanwhile = { change() }
                linked().load() shouldBe true
                meanwhile = {}
                shown(OLD) shouldBe cover
                link(OLD) shouldBe if (cover == "other") "https://pictures.example/other.png" else null
                linked().isAnyMissing() shouldBe false

                if (cover == null) return@pinned
                // The same backup again
                restore(backup)
                link(OLD) shouldBe if (cover == "other") "https://pictures.example/other.png" else null
                shown(OLD) shouldBe cover
            }
        }
    }

    @Test
    fun `Undo of a reset waits for the cover again`() = pinned {
        prepare()
        val pictures = pictures()
        pictures.setCover(OLD, null, waiting = Edit(LINK))
        val _ = pictures.coverNow(OLD).await()
        link(OLD) shouldBe LINK
        linked().load() shouldBe true
        shown(OLD) shouldBe "picture at /cover.png"
    }

    @Test
    fun `Mihon's own menu changes the link with the cover`() = pinned {
        prepare()
        give(OLD, LINK)
        val manga = now.manga(OLD)
        suspend fun store(text: String) = now.covers.setCustomCoverToCache(manga, text.byteInputStream())
        pictures().replace(manga) { store("a page") }
        link(OLD) shouldBe null
        pictures().replace(manga, "https://pictures.example/menu.png".toHttpUrl()) { store("a link") }
        link(OLD) shouldBe "https://pictures.example/menu.png"
        pictures().replace(manga, "https://pictures.example/menu.png?token=1".toHttpUrl()) { store("a key") }
        link(OLD) shouldBe null
        shown(OLD) shouldBe "a key"
        give(OLD, LINK)
        pictures().replace(OLD) { now.covers.deleteCustomCover(OLD) }
        link(OLD) shouldBe null
        linked().isAnyMissing() shouldBe false
    }

    @Test
    fun `a migration takes the link along with its cover, and with that alone`() {
        pinned {
            prepare()
            give(OLD, LINK, text = "theirs")
            now.migrate(OLD, NEW)
            shown(NEW) shouldBe "theirs"
            link(NEW) shouldBe LINK
        }
        // One of a file in the place of one with a link, and the other way round
        for ((old, new) in listOf(null to LINK, LINK to null)) {
            for (isMerge in listOf(false, true)) {
                pinned {
                    prepare()
                    data.exec("UPDATE manga SET user_favorite_at = 1 WHERE id = $NEW")
                    give(OLD, old, text = "old")
                    give(NEW, new, text = "new")
                    if (isMerge) now.sourceMigrates(listOf(OLD), NEW_SOURCE, "/$NEW") else now.migrate(OLD, NEW)
                    withClue("$old, $isMerge") {
                        shown(NEW) shouldBe if (isMerge) "new" else "old"
                        link(NEW) shouldBe if (isMerge) new else old
                    }
                }
            }
        }
        // One that hasn't loaded yet, which replaces none
        for (cover in listOf(null, "new")) {
            pinned {
                prepare()
                data.exec("UPDATE manga SET user_favorite_at = 1 WHERE id = $NEW")
                data.edits.change(OLD) { it.copy(cover = Edit(LINK)) }
                if (cover != null) give(NEW, link = null, text = cover)
                now.migrate(OLD, NEW)
                shown(NEW) shouldBe cover
                link(NEW) shouldBe if (cover == null) LINK else null
            }
        }
    }

    @Test
    fun `an address that is broken, huge or has a key in it is left out, with the rest restored`() = pinned {
        prepare()
        val bad = listOf(
            "\"nothing\"",
            "{\"value\":\"nothing\"}",
            "{\"value\":7}",
            "{\"value\":\"file:///data/cover.png\"}",
            "{\"value\":\"$LINK${"a".repeat(3_000_000)}\"}",
            "{\"value\":\"$LINK?api_key=1\"}",
        )
        bad.forEach { cover ->
            onAnotherPhone()
            restore(backup(OLD).also { it.neiroEdits = """{"author":{"value":"Me"},"cover":$cover}""" })
            now.manga(OLD).author shouldBe "Me"
            linked().load() shouldBe true
            shown(OLD) shouldBe null
            asked.shouldBeEmpty()
            onAnotherPhone()
            restore(backup(OLD).also { it.customThumbnailUrl = cover })
            link(OLD) shouldBe null
        }
    }

    @Test
    fun `a cover of the user's own server is asked for with its login, which goes nowhere else`() = pinned {
        prepare()
        val server = ownServer()
        coEvery { now.sourceManager.getOnlineSources() } returns listOf(server)
        val komga = Origin.tracker(KOMGA)
        val address = "http://192.168.1.4:25600/api/v1/series/1/thumbnail"
        give(OLD, address, from = komga)
        val backup = backup(OLD)
        backup.neiroEdits!! shouldNotContain "secret"
        onAnotherPhone()
        restore(backup)
        linked().load() shouldBe true
        shown(OLD) shouldBe "picture at /api/v1/series/1/thumbnail"
        asked.map { it.header("X-API-Key") } shouldBe listOf("secret")

        for (other in listOf("http://192.168.1.4/thumbnail", "https://evil.example/thumbnail")) {
            onAnotherPhone()
            data.edits.change(OLD) { it.copy(cover = Edit(other, komga)) }
            linked().load() shouldBe true
            asked.shouldBeEmpty()
        }
    }

    @Test
    fun `one site gets two requests at a time, and what was stopped half way goes on`() = pinned {
        prepare()
        val ids = (11L..30L).toList()
        ids.forEach { id ->
            series(id, OLD_SOURCE)
            data.edits.change(id) { it.copy(cover = Edit("https://pictures.example/$id")) }
        }
        meanwhile = { if (asked.size > 8) error("The app is closed") }
        val _ = linked().load()
        val first = ids.filter { shown(it) != null }
        (first.size in 1..8) shouldBe true
        asked.clear()
        meanwhile = {}
        restart()
        linked().load() shouldBe true
        ids.map { shown(it) } shouldBe ids.map { "picture at /$it" }
        asked.map { it.url.encodedPath.drop(1).toLong() } shouldContainExactlyInAnyOrder ids - first.toSet()
        (most.get() <= 2) shouldBe true
    }

    private fun ownServer() = mockk<HttpSource>(relaxed = true) {
        every { id } returns OLD_SOURCE
        every { baseUrl } returns SERVER
        every { headers } returns headersOf("X-API-Key", "secret")
        every { client } returns web
    }

    private fun String.withoutCover() = replace(Regex(""","cover":\{.*?\}"""), "")

    private companion object {
        const val LINK = "https://pictures.example/cover.png"
        const val KOMGA = 6L
        const val SERVER = "http://192.168.1.4:25600"
    }
}
