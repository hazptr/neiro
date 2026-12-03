@file:Suppress("PropertyName")

package eu.kanade.tachiyomi.source.model

import kotlinx.serialization.json.JsonObject
import java.io.Serializable
import kotlin.math.roundToInt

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

    /** URL of a wide banner image of the series. */
    var banner: String?

    var language: String?

    /** Language of the original publication, as an IETF BCP 47 tag. */
    var originalLanguage: String?

    var sexualContent: SexualContent

    /** Percentile score, 0 to 100: tachiyomix 1.7.0-pr1, before [rating]. */
    @Deprecated("Provide SManga.rating instead")
    var score: Int?

    /** Genres, one per item; split from [genre] when the source didn't set them. */
    var genres: List<String>

    var readingMode: ReadingMode?

    var rating: Rating?

    /**
     * Tracker ids by tracker. Extensions built against the keiyoushi preview stub, where this is a `Map<String, String>`
     * (same JVM signature), put tracker names as keys: read keys as [Any].
     */
    var trackers: Map<Tracker, String>

    var externalLinks: List<ExternalLink>

    /** The keiyoushi preview stub's links; tachiyomix 1.7 has [externalLinks]. */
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

    /**
     * A rating. tachiyomix builds it from a percentile [score] (0 to 100); the keiyoushi preview stub from a [value]
     * out of [max], which gives the score `value / max * 100`, rounded (-1 when that isn't a number from 0 to 100).
     * [votes]: ratings behind it, null if unknown.
     */
    class Rating private constructor(
        val score: Int,
        val votes: Int?,
        val value: Double,
        val max: Int,
    ) {
        constructor(score: Int, votes: Int? = null) : this(score, votes, score.toDouble(), 100)

        constructor(value: Double, max: Int, votes: Int? = null) : this(percentOf(value, max), votes, value, max)

        // The keiyoushi preview stub's Rating is a data class: its component and copy functions
        operator fun component1(): Double = value

        operator fun component2(): Int = max

        operator fun component3(): Int? = votes

        fun copy(value: Double = this.value, max: Int = this.max, votes: Int? = this.votes) = Rating(value, max, votes)

        private companion object {
            fun percentOf(value: Double, max: Int): Int {
                if (max <= 0 || !value.isFinite()) return -1
                return (value / max * 100).roundToInt().takeIf { it in 0..100 } ?: -1
            }
        }
    }

    /** A link of the keiyoushi preview stub; tachiyomix 1.7 has [ExternalLink]. */
    data class Link(
        val label: String,
        val url: String,
        val language: String? = null,
    )

    class ExternalLink(
        val label: String,
        val url: String,
        val language: String? = null,
    )

    enum class Tracker {
        AniList,
        Bangumi,
        Comick,
        Hikka,
        Kitsu,
        MangaBaka,
        MangaUpdates,
        MyAnimeList,
        Shikimori,
        AnimePlanet,
        NovelUpdates,
    }

    @Suppress("DEPRECATION")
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
        it.banner = banner
        it.language = language
        it.originalLanguage = originalLanguage
        it.sexualContent = sexualContent
        it.score = score
        if (this is SMangaImpl && it is SMangaImpl) it.explicitGenres = explicitGenres
        it.readingMode = readingMode
        it.rating = rating
        it.trackers = trackers
        it.externalLinks = externalLinks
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
