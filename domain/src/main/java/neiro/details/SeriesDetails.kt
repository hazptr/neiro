package neiro.details

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable
import tachiyomi.domain.manga.model.ContentRating
import tachiyomi.domain.manga.model.ExternalLink
import tachiyomi.domain.manga.model.ExtraInfo
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaRating
import tachiyomi.domain.manga.model.MangaStats
import tachiyomi.domain.manga.model.MangaStatus
import tachiyomi.domain.manga.repository.MangaRepository

/** The details of a series a user can edit, all but its cover. */
@Serializable
@Immutable
data class SeriesDetails(
    val title: String,
    val author: String? = null,
    val artist: String? = null,
    val description: String? = null,
    val status: MangaStatus = MangaStatus.Unknown,
    val genre: List<String>? = null,
    val banner: String? = null,
    val altTitles: List<String> = emptyList(),
    val externalLinks: List<ExternalLink> = emptyList(),
    val extraInfo: List<ExtraInfo> = emptyList(),
    val originalLanguage: String? = null,
    val language: String? = null,
    val contentRating: ContentRating? = null,
    val rating: MangaRating? = null,
    val stats: MangaStats = MangaStats(),
)

/** What this series shows. */
val Manga.details: SeriesDetails
    get() = SeriesDetails(
        title = title,
        author = author,
        artist = artist,
        description = description,
        status = status,
        genre = genre,
        banner = banner,
        altTitles = altTitles,
        externalLinks = externalLinks,
        extraInfo = extraInfo,
        originalLanguage = originalLanguage,
        language = language,
        contentRating = contentRating,
        rating = rating,
        stats = stats,
    )

/** The title its source gave it: what its download folder is named after and its source knows it by. */
val Manga.sourceTitle: String
    get() = given?.title ?: title

/** This series as its source has it, for whatever goes back to the source or into its columns. */
fun Manga.asGiven(): Manga = given?.let { with(it).copy(given = null) } ?: this

/** [manga], read before its source's news were stored, as it had it then; by its title now, which its folder has. */
suspend fun MangaRepository.asGiven(manga: Manga): Manga =
    manga.asGiven().copy(title = getMangaById(manga.id).sourceTitle)

/** This series with the user's [edits], which show only while it is in the library. */
fun Manga.edited(edits: SeriesEdits?): Manga {
    val source = asGiven()
    if (edits == null || !favorite) return source
    val given = source.details
    val shown = edits.on(given)
    return if (shown == given) source else source.with(shown).copy(given = given)
}

private fun Manga.with(details: SeriesDetails) = copy(
    title = details.title,
    author = details.author,
    artist = details.artist,
    description = details.description,
    status = details.status,
    genre = details.genre,
    banner = details.banner,
    altTitles = details.altTitles,
    externalLinks = details.externalLinks,
    extraInfo = details.extraInfo,
    originalLanguage = details.originalLanguage,
    language = details.language,
    contentRating = details.contentRating,
    rating = details.rating,
    stats = details.stats,
)
