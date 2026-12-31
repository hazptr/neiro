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
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.okio.decodeFromBufferedSource
import okhttp3.Headers.Companion.headersOf
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Response
import tachiyomi.domain.manga.model.MangaTracker
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** MangaBaka's catalog: series by their name, and the ids each has on the trackers. It takes no login. */
@Inject
@SingleIn(AppScope::class)
class MangaBakaCatalog(networkHelper: NetworkHelper, private val json: Json) {

    // It took two lookups by id a second for over a minute, and refused some at four
    private val client by lazy {
        networkHelper.client.newBuilder().rateLimit(permits = 5, period = 3.seconds).build()
    }

    // It takes 30 of these a minute
    private val searchClient by lazy {
        networkHelper.client.newBuilder().rateLimit(permits = 30, period = 1.minutes).build()
    }

    /** Until when it wants to be left alone. */
    @Volatile
    private var restsUntil = TimeSource.Monotonic.markNow()

    /** How long it wants to be left alone. */
    val restsFor: Duration get() = (-restsUntil.elapsedNow()).coerceAtLeast(Duration.ZERO)

    /** The entries it finds for [words]. */
    suspend fun search(words: String): List<Entry> {
        val url = url("series/search").addQueryParameter("q", words).addQueryParameter("limit", "$MOST").build()
        return get(url, Search.serializer(), searchClient)?.data.orEmpty()
    }

    /** The entries with [id] on [tracker]. */
    suspend fun byId(tracker: MangaTracker, id: String): List<Entry> {
        if (tracker == MangaTracker.MangaBaka) {
            val entry = single(id) ?: return emptyList()
            // A double goes on as the entry it was merged into
            return listOfNotNull(entry.mergedWith?.let { single("$it") } ?: entry)
        }
        val path = Site.entries.find { it.tracker == tracker }?.path ?: return emptyList()
        val theirs = if (tracker == MangaTracker.MangaUpdates) id.toLongOrNull()?.toString(BASE_36) ?: id else id
        return get(url("source/$path").addPathSegment(theirs).build(), ById.serializer())?.data?.series.orEmpty()
    }

    private suspend fun single(id: String): Entry? =
        get(url("series").addPathSegment(id).build(), Single.serializer())?.data

    /** All it says of the series [id], null when it doesn't know it. */
    internal suspend fun details(id: String): JsonObject? =
        get(url("series").addPathSegment(id).build(), JsonObject.serializer())?.get("data") as? JsonObject

    private fun url(path: String): HttpUrl.Builder = "https://api.mangabaka.org/v1/$path".toHttpUrl().newBuilder()

    /** Null when it doesn't know it, or [url] isn't something it can be asked. */
    private suspend fun <T> get(
        url: HttpUrl,
        type: DeserializationStrategy<T>,
        client: OkHttpClient = this.client,
    ): T? = withContext(Dispatchers.IO) {
        ask(url, client).use { answer ->
            when {
                answer.isSuccessful -> json.decodeFromBufferedSource(type, answer.body.source())
                answer.code == 404 || answer.code == 400 -> null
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

    /** The trackers it has ids for, as it names them in requests ([path]) and in answers ([key]). */
    private enum class Site(val tracker: MangaTracker, val path: String?, val key: String) {
        AniList(MangaTracker.AniList, "anilist", "anilist"),
        AnimePlanet(MangaTracker.AnimePlanet, "anime-planet", "anime_planet"),
        Kitsu(MangaTracker.Kitsu, "kitsu", "kitsu"),
        MangaUpdates(MangaTracker.MangaUpdates, "manga-updates", "manga_updates"),
        MyAnimeList(MangaTracker.MyAnimeList, "my-anime-list", "my_anime_list"),
        Shikimori(MangaTracker.Shikimori, null, "shikimori"),
    }

    @Serializable
    private class ById(val data: Series)

    @Serializable
    private class Series(val series: List<Entry>)

    @Serializable
    private class Single(val data: Entry)

    @Serializable
    private class Search(val data: List<Entry>)

    @Serializable
    data class Entry(
        val id: Long,
        val type: String,
        @SerialName("merged_with") val mergedWith: Long? = null,
        val source: Map<String, SourceId?> = emptyMap(),
        val title: String? = null,
        @SerialName("native_title") val nativeTitle: String? = null,
        @SerialName("romanized_title") val romanizedTitle: String? = null,
        @SerialName("secondary_titles") val secondaryTitles: Map<String, List<Title>?>? = null,
        val titles: List<Title>? = null,
        val year: Int? = null,
        val cover: Cover? = null,
    ) {
        /** All it is called. */
        val names: List<String>
            get() = listOfNotNull(title, nativeTitle, romanizedTitle) +
                secondaryTitles.orEmpty().values.flatMap { it.orEmpty() }.mapNotNull { it.title } +
                titles.orEmpty().mapNotNull { it.title }

        /** Its id on each tracker that has it. */
        val ids: Map<MangaTracker, String>
            get() = buildMap {
                put(MangaTracker.MangaBaka, "$id")
                Site.entries.forEach { site ->
                    val id = source[site.key]?.id?.content ?: return@forEach
                    put(site.tracker, if (site == Site.MangaUpdates) "${id.toLong(BASE_36)}" else id)
                }
            }
    }

    @Serializable
    data class SourceId(val id: JsonPrimitive? = null)

    @Serializable
    data class Title(val title: String? = null)

    /** Its picture in several heights. */
    @Serializable
    data class Cover(val x150: Sizes? = null) {
        @Serializable
        data class Sizes(val x2: String? = null)
    }

    companion object {
        /** The trackers it can be asked by the ids of. */
        val ASKED_BY: Set<MangaTracker> =
            Site.entries.filter { it.path != null }.mapTo(HashSet()) { it.tracker } + MangaTracker.MangaBaka

        /** The trackers whose ids it knows. */
        val TRACKERS: Set<MangaTracker> = Site.entries.mapTo(HashSet()) { it.tracker } + MangaTracker.MangaBaka

        /**
         * [id], as a source names it on [tracker], in the form [Entry.ids] has: MangaUpdates' links have it in base 36.
         */
        fun idOn(tracker: MangaTracker, id: String): String = if (tracker == MangaTracker.MangaUpdates) {
            (id.toLongOrNull() ?: id.toLongOrNull(BASE_36))?.toString() ?: id
        } else {
            id
        }

        private const val BASE_36 = 36
        private const val MOST = 20
        private const val TOO_MANY_REQUESTS = 429
        private val REST = 10.seconds
        private val LONGEST_REST = 1.minutes
        private const val USER_AGENT = "Neiro/${BuildConfig.VERSION_NAME} (https://github.com/hazptr/neiro)"
    }
}

/** Its name, whatever the language. */
internal const val MANGABAKA = "MangaBaka"
