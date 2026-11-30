package neiro.preview

import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.net.URI

/**
 * The series facts a source sets on the extensions lib's preview members, as Neiro stores them. Only what Mihon's own
 * columns don't hold: genres go to Mihon's genre column as before.
 */
@Serializable
data class MangaMeta(
    val altTitles: List<String> = emptyList(),
    val language: String? = null,
    val originalLanguage: String? = null,
    /** `SManga.SexualContent` by name. */
    val sexualContent: String? = null,
    /** Rows stored before the lib's `sexualContent`: SAFE, SUGGESTIVE or ADULT. Read, never written. */
    @SerialName("contentRating") val legacyContentRating: String? = null,
    val score: Int? = null,
    val rating: Rating? = null,
    val readingMode: String? = null,
    val trackers: Map<String, String> = emptyMap(),
    val links: List<Link> = emptyList(),
) {
    @Serializable
    data class Rating(val value: Double, val max: Int, val votes: Int? = null)

    /** [language]: BCP 47 tag of the linked edition, when the source gives one. */
    @Serializable
    data class Link(val label: String, val url: String, val language: String? = null)

    /** Nothing a source set: what an app-side [SManga] holds when the extension doesn't use the preview members. */
    val isEmpty: Boolean get() = copy(sexualContent = null) == MangaMeta() && sexualContent in setOf(null, "Safe")

    /** The rating to show: the site's own, else the percentile [score] on a scale of 10. */
    val shownRating: Rating?
        get() = rating ?: score?.let { Rating(it / 10.0, 10) }

    /**
     * The sexual content level to show, as a `SManga.SexualContent` name; null for Safe, which is also what a source
     * that doesn't set it gives, so it doesn't get a chip.
     */
    val shownSexualContent: String?
        get() {
            val level = sexualContent ?: when (legacyContentRating) {
                "SUGGESTIVE" -> "Suggestive"
                "ADULT" -> "Erotic"
                else -> null
            }
            return level?.takeIf { it in SEXUAL_CONTENT && it != "Safe" }
        }

    /** The reading mode by its current name, also for rows stored with the old constant names. */
    val readingModeName: String?
        get() = when (readingMode) {
            "RIGHT_TO_LEFT" -> "RightToLeft"
            "LEFT_TO_RIGHT" -> "LeftToRight"
            "LONG_STRIP" -> "LongStrip"
            else -> readingMode
        }

    companion object {
        /** What [manga] carries; values that break the lib's contract are dropped. */
        fun of(manga: SManga): MangaMeta = MangaMeta(
            altTitles = manga.altTitles.map(String::trim).filter(String::isNotEmpty)
                .distinctBy(String::lowercase)
                .filterNot { it.equals(manga.titleOrNull(), ignoreCase = true) },
            language = manga.language?.trim()?.takeIf(LANGUAGE_TAG::matches),
            originalLanguage = manga.originalLanguage?.trim()?.takeIf(LANGUAGE_TAG::matches),
            sexualContent = manga.sexualContent.name,
            score = manga.score?.takeIf { it in 0..100 },
            rating = manga.rating?.let { Rating(it.value, it.max, it.votes) }
                ?.takeIf { it.max > 0 && it.value.isFinite() && it.value in 0.0..it.max.toDouble() }
                ?.let { if ((it.votes ?: 0) < 0) it.copy(votes = null) else it },
            readingMode = manga.readingMode?.name,
            trackers = manga.trackers.filter { (key, id) -> key.isNotBlank() && id.isNotBlank() },
            links = manga.links.filter { it.label.isNotBlank() && isWebUrl(it.url) }
                .map { Link(it.label.trim(), it.url, it.language?.takeIf(LANGUAGE_TAG::matches)) },
        )

        private fun SManga.titleOrNull(): String? = try {
            title
        } catch (_: UninitializedPropertyAccessException) {
            null
        }
    }
}

/** The chapter facts a source sets on the preview members, keyed in storage by the chapter's id. */
@Serializable
data class ChapterMeta(
    val number: String? = null,
    val volume: String? = null,
    val scanlators: List<String> = emptyList(),
    val language: String? = null,
    /** `SChapter.ContentAccess` as Open, Unlocked, Locked or Scheduled. */
    val access: String? = null,
    /** For Scheduled: when it unlocks, epoch milliseconds. */
    val unlockAt: Long? = null,
    /** Rows stored before the lib's `contentAccess`. Read, never written. */
    @SerialName("locked") val legacyLocked: Boolean = false,
    val note: String? = null,
) {
    val isEmpty: Boolean get() = this == EMPTY

    /** Locked, or Scheduled and not yet unlocked at [now] (epoch milliseconds). */
    fun isLocked(now: Long): Boolean = when (access ?: if (legacyLocked) "Locked" else null) {
        "Locked" -> true
        "Scheduled" -> unlockAt == null || unlockAt > now
        else -> false
    }

    /** When a Scheduled chapter unlocks, if still ahead of [now]. */
    fun unlocksAt(now: Long): Long? = unlockAt?.takeIf { access == "Scheduled" && it > now }

    companion object {
        val EMPTY = ChapterMeta()

        fun of(chapter: SChapter): ChapterMeta = ChapterMeta(
            number = chapter.number?.trim()?.takeIf(String::isNotEmpty),
            volume = chapter.volume?.trim()?.takeIf(String::isNotEmpty),
            scanlators = chapter.scanlators.map(String::trim).filter(String::isNotEmpty).distinct(),
            language = chapter.language?.trim()?.takeIf(LANGUAGE_TAG::matches),
            access = when (val access = chapter.contentAccess) {
                SChapter.ContentAccess.Open -> null
                SChapter.ContentAccess.Unlocked -> "Unlocked"
                SChapter.ContentAccess.Locked -> "Locked"
                is SChapter.ContentAccess.Scheduled -> "Scheduled"
            },
            unlockAt = (chapter.contentAccess as? SChapter.ContentAccess.Scheduled)?.unlockAt?.toEpochMilliseconds(),
            note = chapter.note?.trim()?.takeIf(String::isNotEmpty),
        )
    }
}

private val SEXUAL_CONTENT = setOf("Safe", "Suggestive", "Sensual", "Erotic", "Pornographic")

internal val LANGUAGE_TAG = Regex("[A-Za-z]{2,3}(-[A-Za-z0-9]{1,8})*")

internal fun isWebUrl(url: String): Boolean = webHost(url) != null

/** Host of an http(s) [url] without a leading `www.`, or null for anything else. */
internal fun webHost(url: String): String? {
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    if (uri.scheme?.lowercase() !in setOf("http", "https")) return null
    return uri.host?.removePrefix("www.")?.takeIf { it.isNotEmpty() }
}

/** Name and page URL of a series on a tracker Neiro knows; null for other keys. */
internal fun trackerLink(key: String, id: String): MangaMeta.Link? {
    val (name, url) = when (key) {
        "anilist" -> "AniList" to "https://anilist.co/manga/$id"
        "myanimelist" -> "MyAnimeList" to "https://myanimelist.net/manga/$id"
        "kitsu" -> "Kitsu" to "https://kitsu.app/manga/$id"
        // Older ids are numbers, newer ones base 36
        "mangaupdates" -> "MangaUpdates" to if (id.all(Char::isDigit)) {
            "https://www.mangaupdates.com/series.html?id=$id"
        } else {
            "https://www.mangaupdates.com/series/$id"
        }
        "animeplanet" -> "Anime-Planet" to "https://www.anime-planet.com/manga/$id"
        "mangabaka" -> "MangaBaka" to "https://mangabaka.org/$id"
        "shikimori" -> "Shikimori" to "https://shikimori.io/mangas/$id"
        "novelupdates" -> "NovelUpdates" to "https://www.novelupdates.com/series/$id"
        else -> return null
    }
    return MangaMeta.Link(name, url).takeIf { isWebUrl(url) && id.none { it == '/' || it == '?' || it == '#' } }
}
