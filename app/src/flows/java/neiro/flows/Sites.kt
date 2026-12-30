package neiro.flows

import android.os.SystemClock
import eu.kanade.tachiyomi.network.NetworkHelper
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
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
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import javax.net.SocketFactory
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** A comic as the sites know it, by its [id] on each. */
class Comic(val title: String, val anilist: Long, val myanimelist: Long, val id: Long = anilist, val chapters: Int = 0)

/**
 * All the web there is: MangaBaka, AniList and MyAnimeList, one server for them. The app's own client asks them, and any
 * other site is unreachable. The user's lists there are what was [sent], kept in [file] while the app is dead.
 */
internal class Sites(private val comics: List<Comic>, private val file: File) {

    /** A change of the user's list on [site]. */
    @Serializable
    data class Sent(val site: String, val id: Long, val status: String, val progress: Int, val isNew: Boolean)

    data class Asked(val host: String, val path: String, val at: Duration, val code: Int)

    val sent = CopyOnWriteArrayList<Sent>(
        if (file.exists()) file.readLines().map { Json.decodeFromString<Sent>(it) } else emptyList(),
    )

    /** Every request; one that didn't get here has 0 for its answer. */
    val asked = CopyOnWriteArrayList<Asked>()

    /** Sites that can't be reached. */
    val gone: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private val resting = ConcurrentHashMap<String, Duration>()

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
    val calls: Int get() = dispatcher?.run { runningCallsCount() + queuedCallsCount() } ?: 0

    private val dispatcher get() = if (::client.isInitialized) client.dispatcher else null

    /** Has the app's one client ask here, before anything used it. */
    fun answerFor(network: NetworkHelper) {
        val trusted = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        client = network.client.newBuilder()
            .dns { host ->
                if (host !in gone && host in ALL) return@dns listOf(LOCAL)
                asked += Asked(host, "", now, 0)
                throw UnknownHostException(host)
            }
            .socketFactory(ToServer(InetSocketAddress(LOCAL, server.port)))
            .sslSocketFactory(trusted.sslSocketFactory(), trusted.trustManager)
            .hostnameVerifier { _, _ -> true }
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
        val answer = when (host.takeIf { rest == null }) {
            null -> null
            MANGABAKA -> mangaBaka(request)
            ANILIST -> aniList(request)
            else -> myAnimeList(request)
        }
        val code = when {
            rest != null -> 429
            answer == null -> 404
            else -> 200
        }
        asked += Asked(host, request.url.encodedPath, now, code)
        val headers = rest?.let { headersOf("Retry-After", "${it.inWholeSeconds}") } ?: headersOf()
        return MockResponse(code, headers, answer?.toString().orEmpty())
    }

    private fun mangaBaka(request: RecordedRequest): JsonElement? {
        if (!request.url.encodedPath.endsWith("/series/search")) return null
        val words = request.url.queryParameter("q").orEmpty()
        return buildJsonObject {
            putJsonArray("data") {
                comics.filter { it.title.contains(words, ignoreCase = true) }.forEach { comic ->
                    addJsonObject {
                        put("id", comic.id)
                        put("type", "manga")
                        put("title", comic.title)
                        putJsonObject("source") {
                            putJsonObject("anilist") { put("id", comic.anilist) }
                            putJsonObject("my_anime_list") { put("id", comic.myanimelist) }
                        }
                    }
                }
            }
        }
    }

    private fun aniList(request: RecordedRequest): JsonElement? {
        val body = Json.parseToJsonElement(request.body!!.utf8()).jsonObject
        val given = body.getValue("variables").jsonObject
        fun number(name: String) = given.getValue(name).jsonPrimitive.long
        fun send(id: Long, isNew: Boolean): JsonObjectBuilder.() -> Unit {
            val status = given.getValue("status").jsonPrimitive.contentOrNull!!
            send(Sent(ANILIST, id, status, given.getValue("progress").jsonPrimitive.int, isNew))
            return { putJsonObject("SaveMediaListEntry") { put("id", id) } }
        }
        val data: JsonObjectBuilder.() -> Unit = when (body.getValue("operationName").jsonPrimitive.contentOrNull) {
            "AniListGetMangaDetails" -> {
                { page("media", comics.filter { it.anilist == number("manga_id") }.map(::media)) }
            }
            "AniListGetLibManga" -> {
                { page("mediaList", listOfNotNull(entry(ANILIST, number("manga_id"))?.let(::listed))) }
            }
            // The entry on the list has the comic's own number here
            "AniListAddManga" -> send(number("manga_id"), isNew = true)
            "AniListUpdateManga" -> send(number("library_id"), isNew = false)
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

    private fun listed(entry: Sent) = buildJsonObject {
        put("id", entry.id)
        put("status", entry.status)
        put("scoreRaw", 0)
        put("progress", entry.progress)
        put("private", false)
        put("startedAt", JsonNull)
        put("completedAt", JsonNull)
        put("media", media(comics.first { it.anilist == entry.id }))
    }

    private fun myAnimeList(request: RecordedRequest): JsonElement? {
        // /v2/manga/<id> or /v2/manga/<id>/my_list_status
        val id = request.url.pathSegments.getOrNull(2)?.toLongOrNull()
        val comic = comics.find { it.myanimelist == id } ?: return null
        if (request.method == "PUT") {
            val form = "https://form.invalid/?${request.body!!.utf8()}".toHttpUrl()
            val progress = form.queryParameter("num_chapters_read")!!.toInt()
            val isNew = entry(MYANIMELIST, comic.myanimelist) == null
            send(Sent(MYANIMELIST, comic.myanimelist, form.queryParameter("status")!!, progress, isNew))
            return status(comic)
        }
        return buildJsonObject {
            put("id", comic.myanimelist)
            put("title", comic.title)
            put("num_chapters", comic.chapters)
            put("main_picture", JsonNull)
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
            put("score", 0)
            put("start_date", JsonNull)
            put("finish_date", JsonNull)
        }
    }

    /** How the user's list on [site] has the comic [id]. */
    fun entry(site: String, id: Long): Sent? = sent.lastOrNull { it.site == site && it.id == id }

    private fun send(what: Sent) {
        sent += what
        file.appendText(Json.encodeToString(what) + "\n")
    }

    /** Connects to the server, whoever is asked for. */
    private class ToServer(private val server: InetSocketAddress) : SocketFactory() {
        override fun createSocket(): Socket = object : Socket() {
            override fun connect(endpoint: SocketAddress?, timeout: Int) =
                super.connect(server, timeout)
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
        private val ALL = setOf(MANGABAKA, ANILIST, MYANIMELIST)
        private val LOCAL = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
    }
}
