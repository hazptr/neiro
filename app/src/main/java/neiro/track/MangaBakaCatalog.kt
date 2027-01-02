package neiro.track

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.HttpException
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.await
import eu.kanade.tachiyomi.network.interceptor.rateLimit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.okio.decodeFromBufferedSource
import logcat.LogPriority
import neiro.names.SeriesName
import okhttp3.Headers.Companion.headersOf
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Response
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.model.MangaTracker
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** Asks MangaBaka's site. It takes no login. */
@Inject
@SingleIn(AppScope::class)
class MangaBakaCatalog(networkHelper: NetworkHelper, private val json: Json) : Catalog {

    // It takes 180 of all others a minute
    private val client by lazy {
        networkHelper.client.newBuilder().rateLimit(permits = 17, period = 6.seconds).build()
    }

    // And 30 of these
    private val searchClient by lazy {
        networkHelper.client.newBuilder().rateLimit(permits = 3, period = 6.seconds).build()
    }

    /** Whether it still finds entries by their full titles as it did: its new address for that may change. */
    @Volatile
    private var hasMatches = true

    /** Until when it wants to be left alone. */
    @Volatile
    private var restsUntil = TimeSource.Monotonic.markNow()

    override val restsFor: Duration get() = (-restsUntil.elapsedNow()).coerceAtLeast(Duration.ZERO)

    /** The entries it finds for [words], without novels. */
    suspend fun search(words: String): List<CatalogEntry> {
        val url = url("series/search").addQueryParameter("q", words).addQueryParameter("type_not", "novel")
            .addQueryParameter("limit", "$MOST").build()
        return get(url, Search.serializer(), searchClient)?.data.orEmpty()
    }

    override suspend fun called(title: String): List<CatalogEntry> {
        // It has no title with the notes some sources add
        val name = SeriesName.withoutEdition(title)
        if (!hasMatches || name.length > LONGEST_TITLE) return search(name)
        return matches(name) ?: search(name).also { hasMatches = false }
    }

    /** Null when it has no such address any more, or says what nobody here can read. */
    private suspend fun matches(title: String): List<CatalogEntry>? {
        val url = url("series/match", version = 2).addQueryParameter("schema", "full")
            .addQueryParameter("q", title).addQueryParameter("limit", "$MOST_MATCHES").build()
        return try {
            get(url, MangaBakaMatches.serializer())?.entries
        } catch (e: SerializationException) {
            logcat(LogPriority.WARN, e) { "MangaBaka: matches in another form" }
            null
        }
    }

    override suspend fun byId(tracker: MangaTracker, id: String): List<CatalogEntry> {
        if (tracker == MangaTracker.MangaBaka) {
            val entry = single(id) ?: return emptyList()
            // A double goes on as the entry it was merged into
            return listOfNotNull(entry.mergedWith?.let { single("$it") } ?: entry)
        }
        val path = CatalogSite.entries.find { it.tracker == tracker }?.path ?: return emptyList()
        val theirs = if (tracker ==
            MangaTracker.MangaUpdates
        ) {
            id.toLongOrNull()?.toString(CatalogSite.BASE_36) ?: id
        } else {
            id
        }
        return get(url("source/$path").addPathSegment(theirs).build(), ById.serializer())?.data?.series.orEmpty()
    }

    private suspend fun single(id: String): CatalogEntry? =
        get(url("series").addPathSegment(id).build(), Single.serializer())?.data

    /** All it says of the series [id], null when it doesn't know it. */
    internal suspend fun details(id: String): JsonObject? =
        get(url("series").addPathSegment(id).build(), JsonObject.serializer())?.get("data") as? JsonObject

    private fun url(path: String, version: Int = 1): HttpUrl.Builder =
        "https://api.mangabaka.org/v$version/$path".toHttpUrl().newBuilder()

    /** Null when it doesn't know it, or [url] isn't something it can be asked. */
    private suspend fun <T> get(
        url: HttpUrl,
        type: DeserializationStrategy<T>,
        client: OkHttpClient = this.client,
    ): T? = withContext(Dispatchers.IO) {
        ask(url, client).use { answer ->
            when {
                answer.isSuccessful -> json.decodeFromBufferedSource(type, answer.body.source())
                answer.code in UNKNOWN -> null
                else -> throw HttpException(answer.code)
            }
        }
    }

    /** Asks once more when it was too much, after as long as it says. */
    private suspend fun ask(url: HttpUrl, client: OkHttpClient): Response {
        val answer = askOnce(url, client)
        if (answer.code != TOO_MANY_REQUESTS) return answer
        answer.close()
        return askOnce(url, client)
    }

    private suspend fun askOnce(url: HttpUrl, client: OkHttpClient): Response {
        rest()
        val answer = client.newCall(GET(url, headersOf("User-Agent", USER_AGENT))).await()
        if (answer.code == TOO_MANY_REQUESTS) {
            val rest = answer.header("Retry-After")?.toIntOrNull()?.seconds ?: REST
            restsUntil = TimeSource.Monotonic.markNow() + rest
        }
        return answer
    }

    private suspend fun rest() {
        val left = restsFor
        if (left > LONGEST_REST) throw HttpException(TOO_MANY_REQUESTS)
        delay(left)
    }

    @Serializable
    private class ById(val data: Series)

    @Serializable
    private class Series(val series: List<CatalogEntry>)

    @Serializable
    private class Single(val data: CatalogEntry)

    @Serializable
    private class Search(val data: List<CatalogEntry>)

    private companion object {
        private const val MOST = 20
        private const val MOST_MATCHES = 50
        private const val LONGEST_TITLE = 500
        private val UNKNOWN = setOf(400, 404, 410)
        private const val TOO_MANY_REQUESTS = 429
        private val REST = 10.seconds
        private val LONGEST_REST = 1.minutes
        private const val USER_AGENT = "Neiro/${BuildConfig.VERSION_NAME} (https://github.com/hazptr/neiro)"
    }
}
