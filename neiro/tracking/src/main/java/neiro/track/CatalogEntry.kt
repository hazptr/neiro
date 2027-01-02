package neiro.track

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import tachiyomi.domain.manga.model.MangaTracker

/** An entry of MangaBaka's catalog, as it answers. */
@Serializable
data class CatalogEntry(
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
    val authors: List<String>? = null,
    val artists: List<String>? = null,
    val genres: List<String>? = null,
    /** A number, or the same as text. */
    @SerialName("total_chapters") val totalChapters: JsonPrimitive? = null,
) {
    val people: List<String> get() = authors.orEmpty() + artists.orEmpty()

    /** How many chapters it has there, null when it doesn't say. */
    val chapters: Int? get() = totalChapters?.content?.toDoubleOrNull()?.toInt()?.takeIf { it > 0 }

    /** All it is called. */
    val names: List<String>
        get() = listOfNotNull(title, nativeTitle, romanizedTitle) +
            secondaryTitles.orEmpty().values.flatMap { it.orEmpty() }.mapNotNull { it.title } +
            titles.orEmpty().mapNotNull { it.title }

    /** Its id on each tracker that has it. */
    val ids: Map<MangaTracker, String>
        get() = buildMap {
            put(MangaTracker.MangaBaka, "$id")
            CatalogSite.entries.forEach { site ->
                val id = source[site.key]?.id?.content ?: return@forEach
                put(site.tracker, if (site == CatalogSite.MangaUpdates) "${id.toLong(CatalogSite.BASE_36)}" else id)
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
}

/** The trackers it has ids for, as it names them in requests ([path]) and in answers ([key]). */
enum class CatalogSite(val tracker: MangaTracker, val path: String?, val key: String) {
    AniList(MangaTracker.AniList, "anilist", "anilist"),
    AnimePlanet(MangaTracker.AnimePlanet, "anime-planet", "anime_planet"),
    Kitsu(MangaTracker.Kitsu, "kitsu", "kitsu"),
    MangaUpdates(MangaTracker.MangaUpdates, "manga-updates", "manga_updates"),
    MyAnimeList(MangaTracker.MyAnimeList, "my-anime-list", "my_anime_list"),
    Shikimori(MangaTracker.Shikimori, null, "shikimori"),
    ;

    companion object {
        /** What the ids in the links of MangaUpdates are written in. */
        const val BASE_36 = 36

        /** The trackers it can be asked by the ids of. */
        val ASKED_BY: Set<MangaTracker> =
            entries.filter { it.path != null }.mapTo(HashSet()) { it.tracker } + MangaTracker.MangaBaka

        /** The trackers whose ids it knows. */
        val TRACKERS: Set<MangaTracker> = entries.mapTo(HashSet()) { it.tracker } + MangaTracker.MangaBaka
    }
}

/** Its name, whatever the language. */
const val MANGABAKA = "MangaBaka"
