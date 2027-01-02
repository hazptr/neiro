package neiro.flows

import android.os.SystemClock
import eu.kanade.tachiyomi.network.NetworkHelper
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.Headers.Companion.headersOf
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import java.net.SocketException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO
import javax.net.SocketFactory
import kotlin.io.encoding.Base64
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * A comic as the sites know it, by its [id] on each. [isNamed]: the source names those of the two trackers;
 * [isHalfNamed]: only that of MyAnimeList. [listed]:
 * how far it is read on the user's lists from the start. [readAgo]: when the user last read it. [started] and [finished]:
 * the dates the user has on the lists, which may be a year alone. [banner]: its address at the source. [by]: who made it,
 * to its source and to MangaBaka. [told]: what a site says of it besides, by the site.
 */
class Comic(
    val title: String,
    val anilist: Long,
    val myanimelist: Long,
    val id: Long = anilist,
    val chapters: Int = 0,
    val isNamed: Boolean = false,
    val isHalfNamed: Boolean = false,
    val listed: Int? = null,
    val readAgo: Duration? = null,
    val started: String? = null,
    val finished: String? = null,
    val banner: String? = null,
    /** How wide its cover is, null without one. */
    val cover: Int? = null,
    val by: String? = null,
    val told: Map<String, Told> = emptyMap(),
)

/** What a site says of a comic, its cover so many pixels wide. */
class Told(val author: String, val tags: List<String>, val summary: String, val cover: Int)

/**
 * All the web there is: MangaBaka, AniList, MyAnimeList and the source's pages, one server for them. The app's own
 * client asks them, and any other site is unreachable. The user's lists there are what was [sent], kept in [file] while
 * the app is dead.
 */
internal class Sites(private val comics: List<Comic>, private val file: File) {

    /** A change of the user's list on [site]. */
    @Serializable
    data class Sent(
        val site: String,
        val id: Long,
        val status: String,
        val progress: Int,
        val isNew: Boolean,
        val score: Int = 0,
        val isGone: Boolean = false,
    ) {
        /** The dates the list has since then. */
        var dates: Dates = Dates()

        /** Those that came with it, also one that was there. */
        var given: Dates = Dates()
    }

    @Serializable
    data class Dates(val start: String? = null, val end: String? = null)

    data class Asked(val host: String, val path: String, val at: Duration, val code: Int)

    val sent = CopyOnWriteArrayList<Sent>(
        if (file.exists()) file.readLines().map { Json.decodeFromString<Sent>(it) } else emptyList(),
    )

    /** Every request; one that didn't get here has 0 for its answer. */
    val asked = CopyOnWriteArrayList<Asked>()

    /** Sites that can't be reached. */
    val gone: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** The phone has a connection. */
    @Volatile
    var isOnline = true
        set(value) {
            field = value
            if (!value) losses.incrementAndGet()
            client.connectionPool.evictAll()
        }

    /** How often the connection went: a request under way then gets no answer. */
    private val losses = AtomicInteger()

    private val resting = ConcurrentHashMap<String, Duration>()

    /** Sites that don't take the user's login any more. */
    val refused: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Sites that have a check of Cloudflare's for the user. */
    val checked: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** How long sites take to answer. */
    val slow = ConcurrentHashMap<String, Duration>()

    /** The source's chapters whose pages can't be had. */
    val broken: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private val now get() = SystemClock.uptimeMillis().milliseconds

    /** [site] answers "too many requests" for [time], and says so. */
    fun rests(site: String, time: Duration) {
        resting[site] = now + time
    }

    private val certificate = HeldCertificate.Builder().build()
    private val server = MockWebServer().apply {
        val own = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        useHttps(own.sslSocketFactory())
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = answer(request)
        }
        start()
    }

    private lateinit var client: OkHttpClient

    /** Requests under way. */
    val calls: Int
        get() = dispatcher?.run {
            val running = runningCallsCount() - Waits.count - CheckPages.waiting
            // Those in the queue wait for them
            if (running == 0) 0 else running + queuedCallsCount()
        } ?: 0

    private val dispatcher get() = if (::client.isInitialized) client.dispatcher else null

    /** Has the app's one client ask here, before anything used it. */
    fun answerFor(network: NetworkHelper) {
        val trusted = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        client = network.client.newBuilder()
            .dns { host ->
                if (isOnline && host !in gone && host in ALL) return@dns listOf(PUBLIC)
                asked += Asked(host, "", now, 0)
                throw UnknownHostException(host)
            }
            .socketFactory(ToServer(InetSocketAddress(LOCAL, server.port)))
            .sslSocketFactory(trusted.sslSocketFactory(), trusted.trustManager)
            .hostnameVerifier { _, _ -> true }
            // Here, where it is known whose thread waits
            .addInterceptor { chain ->
                val before = losses.get()
                val host = chain.request().url.host
                slow[host]?.let(Waits::pass)
                if (losses.get() != before) {
                    asked += Asked(host, "", now, 0)
                    throw SocketException("Software caused connection abort")
                }
                chain.proceed(chain.request())
            }
            .build()
        NetworkHelper::class.java.getDeclaredField("client\$delegate").apply { isAccessible = true }
            .set(network, lazyOf(client))
    }

    /** The app has no connection to [site] any more, or has one again. */
    fun reach(site: String, isThere: Boolean) {
        if (isThere) gone -= site else gone += site
        client.connectionPool.evictAll()
    }

    // What they say

    private fun answer(request: RecordedRequest): MockResponse {
        val host = request.url.host
        val rest = resting[host]?.minus(now)?.takeIf { it.isPositive() }
        val answer = when (host.takeIf { rest == null && it !in refused }) {
            null -> null
            MANGABAKA -> mangaBaka(request)
            ANILIST -> aniList(request)
            SHELF -> return page(request)
            ANIMEPLANET -> return animePlanet(request)
            else -> myAnimeList(request)
        }
        val code = when {
            rest != null -> 429
            host in refused -> 401
            answer == null -> 404
            else -> 200
        }
        asked += Asked(host, request.url.encodedPath, now, code)
        val headers = rest?.let { headersOf("Retry-After", "${it.inWholeSeconds}") } ?: headersOf()
        return MockResponse(code, headers, answer?.toString().orEmpty())
    }

    private fun animePlanet(request: RecordedRequest): MockResponse {
        val path = request.url.encodedPath
        val isStopped = ANIMEPLANET in checked
        asked += Asked(ANIMEPLANET, path, now, if (isStopped) 403 else 200)
        if (isStopped) return check()
        if (path == "/") {
            return MockResponse(200, headersOf(), """IS_USER_LOGGED_IN: true, USER_NAME: "7"; var TOKEN = 'abc1'""")
        }
        // /api/list/<op>/manga/<id>/<value>/<token>
        val (op, _, id, value) = path.removePrefix("/api/list/").split("/")
        val progress = sent.lastOrNull { it.site == ANIMEPLANET && it.id == id.toLong() }?.progress ?: 0
        if (op == "status") return MockResponse(200, headersOf(), """{"success":true}""")
        if (op == "update") {
            send(Sent(ANIMEPLANET, id.toLong(), "2", value.toInt(), isNew = false))
            return MockResponse(200, headersOf(), """{"success":true,"amountRead":$value}""")
        }
        return MockResponse(
            200,
            headersOf(),
            """<form class="myListBar" data-id="$id"><select class="changeStatus"><option value="2" selected></option>
                <option value="5"></option></select><select class="chapters" data-eps="90">
                <option value="$progress" selected></option></select></form>""",
        )
    }

    private fun check() =
        MockResponse(403, headersOf("Server", "cloudflare", "cf-mitigated", "challenge"), "Just a moment...")

    private fun page(request: RecordedRequest): MockResponse {
        val path = request.url.encodedPath
        if (SHELF in checked) return check()
        path.substringAfter("/covers/", "").toIntOrNull()?.let { return cover(it) }
        val code = if (broken.any { path.startsWith("$it/") }) 404 else 200
        asked += Asked(SHELF, path, now, code)
        return MockResponse.Builder().code(code).addHeader("Content-Type", "image/png")
            .body(Buffer().write(PAGE)).build()
    }

    private fun cover(width: Int): MockResponse {
        val bytes = ByteArrayOutputStream()
        val _ = ImageIO.write(BufferedImage(width, width * 3 / 2, BufferedImage.TYPE_INT_RGB), "png", bytes)
        return MockResponse.Builder().addHeader("Content-Type", "image/png")
            .body(Buffer().write(bytes.toByteArray())).build()
    }

    private fun coverOf(told: Told) = coverOf(told.cover)

    /** What it says of one series, by its own number or the one on [ANILIST]. */
    private fun mangaBaka(request: RecordedRequest): JsonElement? {
        val path = request.url.pathSegments
        if ("source" in path) {
            val idOf: (Comic) -> Long = if ("anilist" in path) Comic::anilist else Comic::myanimelist
            val named = comics.filter { "${idOf(it)}" == path.last() }.ifEmpty { return null }
            return buildJsonObject {
                putJsonObject("data") {
                    putJsonArray("series") { named.forEach { comic -> addJsonObject { entry(comic) } } }
                }
            }
        }
        if (path.last() == "search") return found(request)
        if (path.last() == "match") return called(request)
        val comic = comics.find { "${it.id}" == path.last() } ?: return null
        return buildJsonObject { putJsonObject("data") { entry(comic) } }
    }

    private fun JsonObjectBuilder.entry(comic: Comic) {
        put("id", comic.id)
        put("type", "manga")
        put("title", comic.title)
        ids(comic)
        val told = comic.told[MANGABAKA] ?: return
        putJsonArray("authors") { add(told.author) }
        put("description", told.summary)
        putJsonArray("tags_v2") {
            told.tags.forEach { tag ->
                addJsonObject {
                    put("name", tag)
                    put("is_genre", true)
                }
            }
        }
        putJsonObject("cover") { putJsonObject("raw") { put("url", coverOf(told)) } }
    }

    private fun JsonObjectBuilder.ids(comic: Comic) = putJsonObject("source") {
        putJsonObject("anilist") { put("id", comic.anilist) }
        putJsonObject("my_anime_list") { put("id", comic.myanimelist) }
    }

    private fun found(request: RecordedRequest): JsonElement {
        val words = request.url.queryParameter("q").orEmpty()
        return buildJsonObject {
            putJsonArray("data") {
                comics.filter { it.title.contains(words, ignoreCase = true) }.forEach { comic ->
                    addJsonObject { entry(comic) }
                }
            }
        }
    }

    /** At its newer address it only knows whole titles, and has other names for what it says. */
    private fun called(request: RecordedRequest): JsonElement {
        val title = request.url.queryParameter("q").orEmpty()
        return buildJsonObject {
            putJsonArray("data") {
                comics.filter { it.title.equals(title, ignoreCase = true) }.forEach { comic ->
                    addJsonObject {
                        put("id", comic.id)
                        put("type", "manga")
                        ids(comic)
                        putJsonArray("titles") {
                            addJsonObject {
                                put("language", "en")
                                put("title", comic.title)
                                put("is_primary", true)
                            }
                        }
                        (comic.told[MANGABAKA]?.author ?: comic.by)?.let { putJsonArray("authors") { add(it) } }
                        put("total_chapters", CHAPTERS)
                    }
                }
            }
        }
    }

    private fun aniList(request: RecordedRequest): JsonElement? {
        val body = Json.parseToJsonElement(request.body!!.utf8()).jsonObject
        val given = body["variables"]?.jsonObject.orEmpty()
        fun number(name: String) = given.getValue(name).jsonPrimitive.long
        fun send(id: Long, isNew: Boolean): JsonObjectBuilder.() -> Unit {
            val status = given.getValue("status").jsonPrimitive.contentOrNull!!
            val score = given["score"]?.jsonPrimitive?.int ?: 0
            fun date(name: String) = given[name]?.let { it as? JsonObject }?.let { date ->
                listOf("year", "month", "day").mapNotNull { date[it]?.jsonPrimitive?.int }
                    .joinToString("-") { "$it".padStart(2, '0') }
            }
            val sent = Sent(ANILIST, id, status, given.getValue("progress").jsonPrimitive.int, isNew, score)
            send(sent, Dates(date("startedAt"), date("completedAt")))
            return { putJsonObject("SaveMediaListEntry") { put("id", id) } }
        }
        fun takeOff(id: Long): JsonObjectBuilder.() -> Unit {
            send(entry(ANILIST, id)!!.copy(isGone = true))
            return { putJsonObject("DeleteMediaListEntry") { put("deleted", true) } }
        }
        val data: JsonObjectBuilder.() -> Unit = when (body.getValue("operationName").jsonPrimitive.contentOrNull) {
            "AniListGetMangaDetails" -> {
                { page("media", comics.filter { it.anilist == number("manga_id") }.map(::media)) }
            }

            "NeiroAniListDetails" -> {
                { page("media", comics.filter { it.anilist == number("id") }.map(::details)) }
            }

            "AniListGetLibManga" -> {
                { page("mediaList", listOfNotNull(entry(ANILIST, number("manga_id"))?.let(::listed))) }
            }

            // The entry on the list has the comic's own number here
            "AniListAddManga" -> send(number("manga_id"), isNew = true)

            "AniListUpdateManga" -> send(number("library_id"), isNew = false)

            "AniListDeleteManga" -> takeOff(number("library_id"))

            "AniListGetCurrentUser" -> {
                {
                    putJsonObject("Viewer") {
                        put("id", 7)
                        put("name", "Reader")
                        putJsonObject("mediaListOptions") { put("scoreFormat", "POINT_100") }
                    }
                }
            }

            else -> return null
        }
        return buildJsonObject { putJsonObject("data", data) }
    }

    private fun JsonObjectBuilder.page(what: String, all: List<JsonObject>) {
        putJsonObject("Page") { put(what, buildJsonArray { all.forEach(::add) }) }
    }

    private fun media(comic: Comic) = buildJsonObject {
        put("__typename", "Media")
        put("id", comic.anilist)
        put("staff", JsonNull)
        putJsonObject("title") { put("userPreferred", comic.title) }
        put("coverImage", JsonNull)
        put("format", "MANGA")
        put("countryOfOrigin", "JP")
        put("status", "RELEASING")
        put("chapters", comic.chapters.takeIf { it > 0 })
        put("description", "")
        put("startDate", JsonNull)
        put("averageScore", JsonNull)
    }

    private fun details(comic: Comic) = buildJsonObject {
        val told = comic.told[ANILIST]
        put("__typename", "Media")
        putJsonObject("title") { put("userPreferred", comic.title) }
        put("status", "FINISHED")
        put("description", told?.summary)
        putJsonObject("coverImage") { put("extraLarge", told?.let(::coverOf)) }
        putJsonArray("genres") { told?.tags.orEmpty().forEach { add(it) } }
        put("averageScore", 81)
        putJsonObject("staff") {
            putJsonArray("edges") {
                addJsonObject {
                    put("role", "Story & Art")
                    putJsonObject("node") { putJsonObject("name") { put("userPreferred", told?.author) } }
                }
            }
        }
    }

    private fun listed(entry: Sent) = buildJsonObject {
        put("id", entry.id)
        put("status", entry.status)
        put("scoreRaw", entry.score)
        put("progress", entry.progress)
        put("private", false)
        put("startedAt", parts(entry.dates.start))
        put("completedAt", parts(entry.dates.end))
        put("media", media(comics.first { it.anilist == entry.id }))
    }

    /** A year alone has no month and no day. */
    private fun parts(date: String?): JsonElement = date?.split('-')?.map { it.toInt() }?.let { parts ->
        buildJsonObject { listOf("year", "month", "day").forEachIndexed { at, name -> put(name, parts.getOrNull(at)) } }
    } ?: JsonNull

    private fun myAnimeList(request: RecordedRequest): JsonElement? {
        // /v2/manga/<id> or /v2/manga/<id>/my_list_status
        val id = request.url.pathSegments.getOrNull(2)?.toLongOrNull()
        val comic = comics.find { it.myanimelist == id } ?: return null
        if (request.method == "DELETE") {
            send(entry(MYANIMELIST, comic.myanimelist)!!.copy(isGone = true))
            return buildJsonObject { }
        }
        if (request.method == "PUT") {
            val form = "https://form.invalid/?${request.body!!.utf8()}".toHttpUrl()
            val progress = form.queryParameter("num_chapters_read")!!.toInt()
            val score = form.queryParameter("score")!!.toDouble().toInt()
            val isNew = entry(MYANIMELIST, comic.myanimelist) == null
            val sent = Sent(MYANIMELIST, comic.myanimelist, form.queryParameter("status")!!, progress, isNew, score)
            send(sent, Dates(form.queryParameter("start_date"), form.queryParameter("finish_date")))
            return status(comic)
        }
        return buildJsonObject {
            put("id", comic.myanimelist)
            put("title", comic.title)
            put("num_chapters", comic.chapters)
            val told = comic.told[MYANIMELIST]
            put("main_picture", told?.let { buildJsonObject { put("large", coverOf(it)) } } ?: JsonNull)
            if (told != null) put("synopsis", told.summary)
            putJsonArray("genres") { told?.tags.orEmpty().forEach { addJsonObject { put("name", it) } } }
            put("status", "currently_publishing")
            put("media_type", "manga")
            put("start_date", JsonNull)
            put("my_list_status", status(comic))
        }
    }

    private fun status(comic: Comic): JsonElement {
        val entry = entry(MYANIMELIST, comic.myanimelist) ?: return JsonNull
        return buildJsonObject {
            put("is_rereading", false)
            put("status", entry.status)
            put("num_chapters_read", entry.progress)
            put("score", entry.score)
            put("start_date", entry.dates.start)
            put("finish_date", entry.dates.end)
        }
    }

    /** How the user's list on [site] has the comic [id]. */
    fun entry(site: String, id: Long): Sent? {
        val last = sent.lastOrNull { it.site == site && it.id == id }
        if (last != null) return last.takeUnless { it.isGone }
        val isAniList = site == ANILIST
        if (site == ANIMEPLANET) return null
        val comic = comics.find { (if (isAniList) it.anilist else it.myanimelist) == id } ?: return null
        return Sent(site, id, if (isAniList) "CURRENT" else "reading", comic.listed ?: return null, isNew = false)
            .also { it.dates = Dates(comic.started, comic.finished) }
    }

    /** A date that isn't [given] stays, an empty one is taken away. */
    private fun send(what: Sent, given: Dates = Dates()) {
        val was = entry(what.site, what.id)?.dates ?: Dates()
        what.given = given
        what.dates = Dates((given.start ?: was.start)?.ifEmpty { null }, (given.end ?: was.end)?.ifEmpty { null })
        sent += what
        file.appendText(Json.encodeToString(what) + "\n")
    }

    /** Connects to the server, whoever is asked for. */
    private class ToServer(private val server: InetSocketAddress) : SocketFactory() {
        override fun createSocket(): Socket = object : Socket() {
            override fun connect(endpoint: SocketAddress?, timeout: Int) = super.connect(server, timeout)
        }

        override fun createSocket(host: String?, port: Int) = throw UnsupportedOperationException()
        override fun createSocket(host: String?, port: Int, from: InetAddress?, by: Int) = createSocket(host, port)
        override fun createSocket(host: InetAddress?, port: Int) = throw UnsupportedOperationException()
        override fun createSocket(host: InetAddress?, port: Int, from: InetAddress?, by: Int) = createSocket(host, port)
    }

    companion object {
        const val MANGABAKA = "api.mangabaka.org"
        const val ANILIST = "graphql.anilist.co"
        const val MYANIMELIST = "api.myanimelist.net"
        const val ANIMEPLANET = "www.anime-planet.com"
        const val SHELF = "shelf.invalid"

        /** There is no such site, but it can be seen who asks for it. */
        const val STORE = "store.invalid"
        private val ALL = setOf(MANGABAKA, ANILIST, MYANIMELIST, ANIMEPLANET, SHELF)

        /** So many MangaBaka knows of each. */
        private const val CHAPTERS = 12

        /** One dot. */
        val PAGE = Base64.decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mOYsGDDfwAGhALgwaQy5AAAAABJRU5ErkJggg==",
        )
        private val LOCAL = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))

        /** Where the sites seem to be, as some of the app asks nothing at a local address. [ToServer] doesn't go there. */
        private val PUBLIC = InetAddress.getByAddress(byteArrayOf(8, 8, 8, 8))

        /** Where a cover so many pixels [wide] is, a black one. */
        fun coverOf(wide: Int) = "https://$SHELF/covers/$wide"
    }
}
