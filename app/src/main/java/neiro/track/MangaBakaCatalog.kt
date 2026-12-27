package neiro.track

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.HttpException
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.network.interceptor.rateLimit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Headers.Companion.headersOf
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import tachiyomi.domain.manga.model.MangaTracker
import kotlin.time.Duration.Companion.seconds

/** MangaBaka's catalog, which knows the ids a series has on other trackers. It takes no login. */
@Inject
@SingleIn(AppScope::class)
class MangaBakaCatalog(networkHelper: NetworkHelper, private val json: Json) {

    // It takes 30 searches a minute, five at once
    private val client by lazy {
        networkHelper.client.newBuilder().rateLimit(permits = 5, period = 15.seconds).build()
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

    suspend fun byTitle(title: String): List<Entry> {
        val url = url("series/search")
            .addQueryParameter("q", title)
            .addQueryParameter("type_not", "novel")
            .addQueryParameter("limit", "25")
            .build()
        return get(url, Found.serializer())?.data.orEmpty()
    }

    private suspend fun single(id: String): Entry? =
        get(url("series").addPathSegment(id).build(), Single.serializer())?.data

    private fun url(path: String): HttpUrl.Builder = "https://api.mangabaka.org/v1/$path".toHttpUrl().newBuilder()

    /** Null when it doesn't know it, or [url] isn't something it can be asked. */
    private suspend fun <T> get(url: HttpUrl, type: DeserializationStrategy<T>): T? = withContext(Dispatchers.IO) {
        try {
            client.newCall(GET(url, headersOf("User-Agent", USER_AGENT))).awaitSuccess()
                .use { json.decodeFromString(type, it.body.string()) }
        } catch (e: HttpException) {
            if (e.code != 404 && e.code != 400) throw e
            null
        }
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
    private class Found(val data: List<Entry>)

    @Serializable
    data class Entry(
        val id: Long,
        val type: String,
        @SerialName("merged_with") val mergedWith: Long? = null,
        val titles: List<Title>? = null,
        val authors: List<String>? = null,
        val artists: List<String>? = null,
        val source: Map<String, SourceId?> = emptyMap(),
    ) {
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
    data class Title(val title: String)

    @Serializable
    data class SourceId(val id: JsonPrimitive? = null)

    companion object {
        /** The trackers whose ids it knows. */
        val TRACKERS: Set<MangaTracker> = Site.entries.mapTo(HashSet()) { it.tracker } + MangaTracker.MangaBaka

        /** [id], as a source names it on [tracker], in the form [Entry.ids] has: MangaUpdates' links have it in base 36. */
        fun idOn(tracker: MangaTracker, id: String): String =
            if (tracker == MangaTracker.MangaUpdates) {
                (id.toLongOrNull() ?: id.toLongOrNull(BASE_36))?.toString() ?: id
            } else {
                id
            }

        private const val BASE_36 = 36
        private const val USER_AGENT = "Neiro/${BuildConfig.VERSION_NAME} (https://github.com/hazptr/neiro)"
    }
}
