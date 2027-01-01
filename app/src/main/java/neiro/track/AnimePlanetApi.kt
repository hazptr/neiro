package neiro.track

import android.content.Context
import android.webkit.CookieManager
import eu.kanade.tachiyomi.data.database.models.Track
import eu.kanade.tachiyomi.data.track.model.TrackSearch
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.HttpException
import eu.kanade.tachiyomi.network.await
import eu.kanade.tachiyomi.network.interceptor.CloudflareInterceptor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import neiro.network.CheckNeeded
import neiro.network.Refused
import okhttp3.Call
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import java.io.IOException
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** The site's own list calls, as its series page makes them. */
class AnimePlanetApi(
    private val tracker: AnimePlanet,
    private val client: OkHttpClient,
    private val json: Json,
    private val context: Context,
    private val time: TimeSource = TimeSource.Monotonic,
    /** Whether a check in the way of the request made now would be shown to the user. */
    private val canAsk: () -> Boolean = { false },
) {

    private val apiHeaders = Headers.Builder()
        .add("Accept", "application/json, text/javascript, */*; q=0.01")
        .add("X-Requested-With", "XMLHttpRequest")
        .build()

    private val sessionLock = Mutex()

    // Bumped by each logout, so a session read that was already under way doesn't sign the user back in
    @Volatile
    private var sessionGeneration = 0

    /** Doesn't try to pass a check in a WebView of its own. */
    private val plainClient by lazy {
        client.newBuilder().apply { interceptors().removeAll { it is CloudflareInterceptor } }.build()
    }

    // One request at a time: the others would each open a WebView for the same check
    private val asking = Mutex()

    @Volatile
    private var asked: Call? = null

    /** When the last check wasn't passed, null once the site answered again. */
    @Volatile
    private var stoppedAt: TimeMark? = null

    /** The user's entry for the series [id]: status 0 when it isn't on their list. */
    suspend fun getEntry(id: Long): Entry = Entry.parse(withToken { api("/api/list/get/manga/$id/$it") })

    /** Writes [track]'s status, chapters and rating where the list differs, and returns the list's state after. */
    suspend fun update(track: Track): Track {
        val id = track.remote_id
        var entry = getEntry(id)
        val statusChanged = track.status != entry.status
        if (statusChanged) {
            write("status", id, "${track.status}")
            // A status brings its own changes: Read fills in the chapters, Want to Read and Won't Read clear them
            entry = getEntry(id)
        }

        // Past a status change the site's values stand, unless the new status keeps the user's. Otherwise the user
        // asked for the value, so a status that can't take it gets the site's own reason
        val chapters = track.last_chapter_read.toInt().coerceAtMost(entry.maxChapters)
        // The site counts chapters or volumes, never both, and only up to the chapters it knows of
        val countsChapters = entry.maxChapters > 0 && entry.volumes == 0
        if (countsChapters && chapters != entry.chapters && (!statusChanged || entry.status in KEEPS_PROGRESS)) {
            val read = write("update", id, "$chapters/0")
            entry = entry.copy(chapters = read["amountRead"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: chapters)
        }

        val rating = (track.score * 2).toInt().coerceIn(0, 10) / 2.0
        if (rating != entry.rating && (!statusChanged || entry.status in RATED)) {
            // As the site writes it: 4.5, 5, 0
            write("rate", id, if (rating % 1.0 == 0.0) "${rating.toInt()}" else "$rating")
            entry = entry.copy(rating = rating)
        }

        return entry.copyTo(track)
    }

    suspend fun remove(id: Long) {
        write("status", id, "0")
    }

    suspend fun search(query: String): List<TrackSearch> {
        SERIES_URL.find(query)?.let { match ->
            return listOfNotNull(document(GET("$BASE_URL/manga/${match.groupValues[1]}")).seriesResult())
        }

        val url = "$BASE_URL/manga/all".toHttpUrl().newBuilder().addQueryParameter("name", query).build()
        val document = document(GET(url))
        // An exact title match goes straight to the series' page
        document.seriesResult()?.let { return listOf(it) }
        return document.select("li.card[data-type=manga][data-id]").mapNotNull { it.cardResult() }
    }

    /** The page of the series at [url], which needs no login; null when there is none. */
    suspend fun page(url: String): Document? = try {
        url.toHttpUrlOrNull()?.let { document(GET(it)) }?.takeIf { it.selectFirst("h1[itemprop=name]") != null }
    } catch (e: HttpException) {
        if (e.code == NOT_FOUND) null else throw e
    }

    /**
     * Reads the signed in user's name and list token from a page of the site and keeps both, or throws [SignedOut].
     * A caller whose token went stale passes it as [staleToken], so concurrent callers read the page once. [isOnPage]:
     * the user has the site open to log in or to pass its check.
     */
    @IgnorableReturnValue
    suspend fun refreshSession(staleToken: String? = null, isOnPage: Boolean = false): String = sessionLock.withLock {
        if (staleToken != null && tracker.getPassword().let { it.isNotEmpty() && it != staleToken }) {
            return@withLock tracker.getUsername()
        }
        val generation = sessionGeneration
        val html = fetch(GET(BASE_URL), isOnPage)
        // Logged out meanwhile, and maybe logged in anew: this says nothing of that
        if (generation != sessionGeneration) throw noAnswer()
        val username = USERNAME.find(html)?.groupValues?.get(1)
        val token = TOKEN.find(html)?.groupValues?.get(1)
        // Each page of the site has it, empty for one who isn't signed in
        if (token?.isEmpty() == true) {
            tracker.saveCredentials("", "")
            throw signedOut()
        }
        if (!LOGGED_IN.containsMatchIn(html) || username.isNullOrEmpty() || token == null) throw noAnswer()
        tracker.saveCredentials(username, token)
        tracker.saveDisplayUsername(username)
        // The page may have renewed the session. Its cookies are written out by themselves only some time later, and the
        // app may be gone by then
        withContext(Dispatchers.IO) { CookieManager.getInstance().flush() }
        username
    }

    /** Forgets the site's session, so the next sign in starts from the login page. */
    fun clearSession() {
        sessionGeneration++
        // Its answer could bring the session back
        asked?.cancel()
        // Mihon's cookie jar only matches the first name of a cookie header when removing by name
        val cookies = CookieManager.getInstance()
        SESSION_COOKIES.forEach { cookies.setCookie(BASE_URL, "$it=; Max-Age=0; Path=/; Secure; HttpOnly") }
        cookies.flush()
    }

    @IgnorableReturnValue
    private suspend fun write(op: String, id: Long, value: String): JsonObject {
        val body = withToken { api("/api/list/$op/manga/$id/$value/$it") }
        val result = json.parseToJsonElement(body).jsonObject
        if (result["success"]?.jsonPrimitive?.booleanOrNull != true) {
            throw result["error"]?.jsonPrimitive?.contentOrNull?.let(::Refused)
                ?: IOException(context.stringResource(MR.strings.unknown_error))
        }
        return result
    }

    /**
     * Runs [call] with the session's list token. The token changes with each sign in, and a stale one is answered
     * with a plain "Forbidden", so that reads the token again from a page and retries once.
     */
    private suspend fun withToken(call: suspend (String) -> String): String {
        val token = tracker.getPassword()
        val body = call(token)
        if (body.trim() != FORBIDDEN) return body
        refreshSession(staleToken = token)
        val retried = call(tracker.getPassword())
        if (retried.trim() == FORBIDDEN) throw noAnswer()
        return retried
    }

    private suspend fun api(path: String): String = fetch(GET(BASE_URL + path, apiHeaders))

    /**
     * After a check that wasn't passed nothing is asked for a while, unless the user [isOnPage]: then the check is his,
     * and a WebView beside it would throw away what he gets for it. Nor does that hold for what he does himself, as long as
     * he can be shown the check.
     */
    private suspend fun fetch(request: Request, isOnPage: Boolean = false): String = asking.withLock {
        val canAsk = canAsk()
        if (!isOnPage && !canAsk && stoppedAt?.let { it.elapsedNow() < REST } == true) throw checkNeeded()
        val call = (if (isOnPage && tracker.isStopped.get()) plainClient else client).newCall(request)
        asked = call
        try {
            withContext(Dispatchers.IO) { call.await().use { read(it, isOnPage) } }
        } catch (e: IOException) {
            if (e.message != context.stringResource(MR.strings.information_cloudflare_bypass_failure)) throw e
            throw stopped()
        } finally {
            asked = null
        }
    }

    private fun read(response: Response, isOnPage: Boolean): String {
        if (response.header("cf-mitigated") == "challenge") throw stopped()
        stoppedAt = null
        if (tracker.isStopped.get()) {
            tracker.isStopped.set(false)
            // On the page the login comes first
            if (!isOnPage) tracker.sendWaiting()
        }
        if (!response.isSuccessful) throw HttpException(response.code)
        return response.body.string()
    }

    private fun stopped(): CheckNeeded {
        stoppedAt = time.markNow()
        tracker.isStopped.set(true)
        return checkNeeded()
    }

    private fun checkNeeded() = CheckNeeded(context.stringResource(MR.strings.neiro_tracking_check))

    private fun noAnswer() = IOException(context.stringResource(MR.strings.exception_unknown_host, tracker.name))

    private suspend fun document(request: Request): Document = Jsoup.parse(fetch(request), request.url.toString())

    private fun signedOut() = SignedOut(context.stringResource(MR.strings.login_title, tracker.name))

    /** The site says that the user isn't signed in. */
    class SignedOut(message: String) : IOException(message)

    /** The series a series page is about, or null for any other page. */
    private fun Document.seriesResult(): TrackSearch? {
        val form = selectFirst("form.myListBar[data-mode=manga][data-id]") ?: return null
        val title = selectFirst("h1[itemprop=name]")?.text() ?: return null
        val path = selectFirst("meta[property=og:url]")?.attr("content")?.toHttpUrl()?.encodedPath ?: return null
        val entry = Entry.parse(form)
        val years = selectFirst(".entryBar .iconYear")?.text().orEmpty()
        return TrackSearch.create(AnimePlanet.ID).apply {
            remote_id = entry.id
            this.title = title
            tracking_url = BASE_URL + path
            total_chapters = if (entry.finished) entry.maxChapters.toLong() else 0
            cover_url = selectFirst("img[itemprop=image]")?.absUrl("src").orEmpty()
            summary = selectFirst(".synopsisManga")?.text().orEmpty()
            setYears(years)
        }
    }

    private fun Element.cardResult(): TrackSearch? {
        val link = selectFirst("a[href]") ?: return null
        // The card's tooltip is an HTML snippet in the link's title
        val tooltip = Jsoup.parseBodyFragment(link.attr("title"))
        val years = tooltip.selectFirst("li.iconYear")?.text().orEmpty()
        // "Vol: 14; Ch: 270", or "Ch: 266+" for a series still releasing
        val chapters = CHAPTER_COUNT.find(tooltip.selectFirst("li.iconVol")?.text().orEmpty())
        return TrackSearch.create(AnimePlanet.ID).apply {
            remote_id = attr("data-id").toLongOrNull() ?: return null
            title = selectFirst("h3.cardName")?.text() ?: return null
            tracking_url = link.absUrl("href")
            total_chapters = chapters
                ?.takeIf { it.groupValues[2].isEmpty() && !years.endsWith("?") }
                ?.groupValues?.get(1)?.toLongOrNull()
                ?: 0
            cover_url = selectFirst("img")?.let { it.absUrl("data-src").ifEmpty { it.absUrl("src") } }.orEmpty()
            summary = tooltip.selectFirst("p")?.text().orEmpty()
            setYears(years)
        }
    }

    private fun TrackSearch.setYears(years: String) {
        start_date = years.substringBefore(" - ").trim()
        publishing_status = when {
            years.isEmpty() -> ""
            years.trim().endsWith("?") -> context.stringResource(MR.strings.ongoing)
            else -> context.stringResource(MR.strings.completed)
        }
    }

    /** The user's entry as the site's list form shows it. */
    data class Entry(
        val id: Long,
        val status: Long,
        val chapters: Int,
        val maxChapters: Int,
        val volumes: Int,
        val rating: Double,
        // The site only offers Read once a series has finished
        val finished: Boolean,
    ) {
        fun copyTo(track: Track): Track = track.apply {
            status = this@Entry.status
            last_chapter_read = chapters.toDouble()
            total_chapters = if (finished) maxChapters.toLong() else 0
            score = rating
        }

        companion object {
            fun parse(html: String): Entry = parse(
                Jsoup.parseBodyFragment(html).selectFirst("form.myListBar")
                    ?: throw IOException("No list form in the response"),
            )

            fun parse(form: Element): Entry {
                val chapters = form.selectFirst("select.chapters")
                return Entry(
                    id = form.attr("data-id").toLong(),
                    status = form.selectFirst("select.changeStatus option[selected]")?.attr("value")?.toLongOrNull()
                        ?: 0,
                    chapters = chapters?.selectFirst("option[selected]")?.attr("value")?.toIntOrNull() ?: 0,
                    maxChapters = chapters?.attr("data-eps")?.toIntOrNull() ?: 0,
                    volumes = form.selectFirst("select.volumes option[selected]")?.attr("value")?.toIntOrNull() ?: 0,
                    rating = form.selectFirst(".rateme")?.attr("name")?.toDoubleOrNull() ?: 0.0,
                    finished = form.selectFirst("select.changeStatus option[value=1]") != null,
                )
            }
        }
    }

    companion object {
        const val BASE_URL = "https://www.anime-planet.com"

        /** Whether [html], as a WebView quotes it, is a page of the site itself for one who is signed in. */
        internal fun isSignedInPage(html: String) = LOGGED_IN.containsMatchIn(html.replace("\\", ""))

        private const val FORBIDDEN = "Forbidden"
        private const val NOT_FOUND = 404

        /** How long the app doesn't try a check again by itself. */
        private val REST = 15.minutes

        // The site's and its forum's: a forum session left behind keeps the login page from showing its form
        private val SESSION_COOKIES = listOf("ap", "REMEMBERME", "patreon", "xf_session", "xf_user")

        // Statuses whose chapters a status change keeps, and those that take a rating
        private val KEEPS_PROGRESS = setOf(AnimePlanet.READING, AnimePlanet.STALLED, AnimePlanet.DROPPED)
        private val RATED = KEEPS_PROGRESS + AnimePlanet.READ

        private val SERIES_URL = Regex("""anime-planet\.com/manga/(?!all\b|tags\b)([^/?#\s]+)""")
        private val CHAPTER_COUNT = Regex("""Ch:\s*(\d+)(\+?)""")
        private val TOKEN = Regex("""var TOKEN = '([0-9a-f]*)'""")
        private val USERNAME = Regex(""""?USER_NAME"?\s*:\s*"([^"]*)"""")
        private val LOGGED_IN = Regex(""""?IS_USER_LOGGED_IN"?\s*:\s*true""")
    }
}
