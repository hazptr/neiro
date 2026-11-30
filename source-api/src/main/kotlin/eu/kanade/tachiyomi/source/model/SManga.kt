@file:Suppress("PropertyName")

package eu.kanade.tachiyomi.source.model

import kotlinx.serialization.json.JsonObject
import java.io.Serializable

interface SManga : Serializable {

    var url: String

    var title: String

    var thumbnail_url: String?

    var artist: String?

    var author: String?

    var status: Int

    var description: String?

    var genre: String?

    var update_strategy: UpdateStrategy

    var initialized: Boolean

    /**
     * Extra metadata associated with the manga.
     *
     * The JSON object is not visible to users and intended for internal or source-specific
     * purposes. Apps may define their own namespaced keys (e.g., `"mihon.*"`) for sources to populate.
     *
     * This allows apps to attach and ask for custom information without affecting the visible
     * manga data.
     *
     * @since tachiyomix 1.6
     */
    var memo: JsonObject

    // Members of the extensions lib's preview API (tachiyomix 1.7 and keiyoushi metadata).

    var altTitles: List<String>

    var language: String?

    /** Language of the original publication, as an IETF BCP 47 tag. */
    var originalLanguage: String?

    var sexualContent: SexualContent

    var score: Int?

    /** Genres, one per item; split from [genre] when the source didn't set them. */
    var genres: List<String>

    var readingMode: ReadingMode?

    var rating: Rating?

    var trackers: Map<String, String>

    var links: List<Link>

    enum class SexualContent {
        Safe,
        Suggestive,
        Sensual,
        Erotic,
        Pornographic,
    }

    enum class ReadingMode {
        RightToLeft,
        LeftToRight,
        LongStrip,
    }

    data class Rating(
        val value: Double,
        val max: Int,
        val votes: Int? = null,
    )

    data class Link(
        val label: String,
        val url: String,
        val language: String? = null,
    )

    fun copy() = create().also {
        it.url = url
        it.title = title
        it.artist = artist
        it.author = author
        it.description = description
        it.genre = genre
        it.status = status
        it.thumbnail_url = thumbnail_url
        it.update_strategy = update_strategy
        it.initialized = initialized
        it.memo = memo
        it.altTitles = altTitles
        it.language = language
        it.originalLanguage = originalLanguage
        it.sexualContent = sexualContent
        it.score = score
        if (this is SMangaImpl && it is SMangaImpl) it.explicitGenres = explicitGenres
        it.readingMode = readingMode
        it.rating = rating
        it.trackers = trackers
        it.links = links
    }

    companion object {
        const val UNKNOWN = 0
        const val ONGOING = 1
        const val COMPLETED = 2
        const val LICENSED = 3
        const val PUBLISHING_FINISHED = 4
        const val CANCELLED = 5
        const val ON_HIATUS = 6
        const val DROPPED = 7
        const val UPCOMING = 8

        fun create(): SManga {
            return SMangaImpl()
        }
    }
}
