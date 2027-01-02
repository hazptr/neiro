package neiro.track.sites

import eu.kanade.tachiyomi.data.track.BaseTracker
import eu.kanade.tachiyomi.data.track.TrackerDependencies
import eu.kanade.tachiyomi.data.track.trackerJson
import eu.kanade.tachiyomi.source.Source
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer

/** How the series stands on the user's list, in the tracker's own numbers. */
internal data class Standing(
    val status: Long,
    val chapters: Double = 0.0,
    /** How many chapters it has, null while the site doesn't know. */
    val total: Int? = TOTAL,
    val volumes: Int = if (chapters > 0) 1 else 0,
    val score: Double = 0.0,
    val start: String? = null,
    val end: String? = null,
    val isPrivate: Boolean = false,
) {
    companion object {
        const val TOTAL = 10
        const val VOLUMES = 3
    }
}

/**
 * A tracker's site with one series on it, number [ID], answering as the real one does. No request leaves the test: each
 * is answered here and written down in [asked].
 */
internal abstract class SiteStandIn(val name: String) {

    /** The user's entry, null when the series isn't on the list. */
    var standing: Standing? = null

    val asked = ArrayList<String>()

    /** What the GraphQL requests ask, each once. */
    val documents = LinkedHashMap<String, String>()

    /** The tracker's numbers for entries the user put on hold or plans to read, null without such a status. */
    abstract val onHold: Long?
    abstract val planned: Long?

    /** A score the site takes, as the app stores it, and the same in the tracker's list. */
    open val score: Pair<Double, String>? = 7.0 to "7"

    /** Where the series is on the site, as the app keeps it. */
    open val seriesUrl: String = "https://site.example/manga/$ID"

    /** For the servers of one's own: the source their series come from. */
    open val source: Source? = null

    val client: OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        asked += request.told()
        val answer = answer(request)
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(if (answer == null) 404 else 200)
            .message("")
            .body((answer ?: "{}").toResponseBody("application/json".toMediaType()))
            .build()
    }.build()

    /** The tracker with the user logged in. */
    abstract fun tracker(dependencies: TrackerDependencies): BaseTracker

    /** What the site says to [request], null for what it doesn't have. */
    protected abstract fun answer(request: Request): String?

    private fun Request.told(): String {
        val text = text()
        val operation = operation() ?: return listOf(method, "$url", text).filter { it.isNotEmpty() }.joinToString(" ")
        documents[operation] = json().getValue("query").jsonPrimitive.content.replace(Regex("\\s+"), " ")
        return "$method $url $operation ${variables()}"
    }

    protected fun Request.text(): String = Buffer().also { body?.writeTo(it) }.readUtf8()

    protected fun Request.json(): JsonObject = trackerJson.parseToJsonElement(text()).jsonObject

    /** The name of a GraphQL request. */
    protected fun Request.operation(): String? {
        val isGraphQl = url.encodedPath.endsWith("graphql") || url.host == "graphql.anilist.co"
        return if (isGraphQl) json().text("operationName") else null
    }

    protected fun Request.variables(): JsonObject = json().getValue("variables").jsonObject

    protected fun JsonObject.text(name: String): String? = this[name]?.jsonPrimitive?.contentOrNull

    companion object {
        const val ID = 7L
        const val TITLE = "Little Nemo"
        const val TOKEN = "token"

        /** Long after the tests' time. */
        const val LATE = 99_999_999_999L
    }
}
