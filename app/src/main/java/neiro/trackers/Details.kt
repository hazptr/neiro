package neiro.trackers

import tachiyomi.domain.manga.model.ContentRating
import tachiyomi.domain.manga.model.ExternalLink
import tachiyomi.domain.manga.model.MangaStatus

/** What a site says about a series. What it doesn't say is null or empty, never a guess. */
data class Details(
    val title: String? = null,
    /** Without [title]. */
    val names: List<Name> = emptyList(),
    val authors: List<String> = emptyList(),
    val artists: List<String> = emptyList(),
    /** Plain text, paragraphs apart by an empty line. */
    val description: String? = null,
    /** Genres first. None that give the story away. */
    val tags: List<String> = emptyList(),
    val status: MangaStatus? = null,
    /** The largest there is. One on the user's own server loads only through its source. */
    val cover: String? = null,
    val banner: String? = null,
    /** As a BCP 47 tag. */
    val originalLanguage: String? = null,
    val contentRating: ContentRating? = null,
    /** Of 100. */
    val rating: Int? = null,
    val year: Int? = null,
    val links: List<ExternalLink> = emptyList(),
    val facts: List<Fact> = emptyList(),
)

/** [language] is a BCP 47 tag, null when the site doesn't tell. */
data class Name(val text: String, val language: String? = null)

/** A line the site states that has no field of its own. */
data class Fact(val kind: Kind, val value: String) {
    /** [LICENSEE]: who publishes it in the site's own language, English on most. */
    enum class Kind { PUBLISHER, LICENSEE, MAGAZINE }
}

/** Where a series is on a site. Hikka, Anime-Planet, Komga and Kavita go by [url], Komga and Suwayomi by [sourceId] too. */
data class Place(val remoteId: Long, val url: String, val sourceId: Long)

/** A site that can be asked for a series' details. */
internal fun interface DetailsSite {
    /** Null when it has no such series. Throws what [TrackerDetails] tells apart. */
    suspend fun details(at: Place): Details?
}
