package neiro.preview

import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.serialization.Serializable
import java.net.URI

/**
 * The series facts a source sets on the extensions lib's preview members, as Neiro stores them. Only what Mihon's own
 * columns don't hold: genres go to Mihon's genre column as before.
 */
@Serializable
data class MangaMeta(
    val altTitles: List<String> = emptyList(),
    val banner: String? = null,
    val language: String? = null,
    val originalLanguage: String? = null,
    /** `SManga.SexualContent` by name. */
    val sexualContent: String? = null,
    val rating: Rating? = null,
    val readingMode: String? = null,
    /** Tracker ids by `SManga.Tracker` name, or by the key a source built against the keiyoushi preview stub gave. */
    val trackers: Map<String, String> = emptyMap(),
    /** The source's `externalLinks` and `links`, one per URL. */
    val links: List<Link> = emptyList(),
) {
    /** A percentile [score], 0 to 100, from [votes] ratings if known. */
    @Serializable
    data class Rating(val score: Int, val votes: Int? = null)

    /** [language]: BCP 47 tag of the linked edition, when the source gives one. */
    @Serializable
    data class Link(val label: String, val url: String, val language: String? = null)

    /** Nothing a source set: what an app-side [SManga] holds when the extension doesn't use the preview members. */
    val isEmpty: Boolean get() = copy(sexualContent = null) == MangaMeta() && sexualContent in setOf(null, "Safe")

    /**
     * The tracker chips: known trackers (matched by name, case-insensitively) in the lib's order with their page, then
     * other keys as given, linked when the id is a web URL itself.
     */
    val shownTrackers: List<Link>
        get() {
            val known = mutableMapOf<SManga.Tracker, String>()
            val other = mutableListOf<Link>()
            trackers.forEach { (key, id) ->
                if (id.isBlank()) return@forEach
                val tracker = SManga.Tracker.entries.firstOrNull { it.name.equals(key, ignoreCase = true) }
                when {
                    tracker != null -> known.putIfAbsent(tracker, id)
                    isWebUrl(id) -> other += Link(key, id)
                    else -> other += Link("$key: $id", "")
                }
            }
            return known.entries.sortedBy { it.key.ordinal }
                .map { (tracker, id) -> Link(tracker.title, trackerUrl(tracker, id).orEmpty()) } + other
        }

    /**
     * The sexual content level to show, as a `SManga.SexualContent` name; null for Safe, which is also what a source
     * that doesn't set it gives, so it doesn't get a chip.
     */
    val shownSexualContent: String?
        get() = sexualContent?.takeIf { it in SEXUAL_CONTENT && it != "Safe" }

    companion object {
        /** What [manga] carries; values that break the lib's contract are dropped. */
        fun of(manga: SManga): MangaMeta = MangaMeta(
            altTitles = manga.altTitles.map(String::trim).filter(String::isNotEmpty)
                .distinctBy(String::lowercase)
                .filterNot { it.equals(manga.titleOrNull(), ignoreCase = true) },
            language = manga.language?.trim()?.takeIf(LANGUAGE_TAG::matches),
            originalLanguage = manga.originalLanguage?.trim()?.takeIf(LANGUAGE_TAG::matches),
            sexualContent = manga.sexualContent.name,
            rating = ratingOf(manga),
            readingMode = manga.readingMode?.name,
            banner = manga.banner?.trim()?.takeIf(::isWebUrl),
            trackers = trackersOf(manga),
            links = (
                manga.externalLinks.map { Link(it.label, it.url, it.language) } +
                    manga.links.map { Link(it.label, it.url, it.language) }
                )
                .filter { it.label.isNotBlank() && isWebUrl(it.url) }
                .map { Link(it.label.trim(), it.url, it.language?.takeIf(LANGUAGE_TAG::matches)) }
                .distinctBy { it.url },
        )

        /**
         * Tracker ids by key: the `SManga.Tracker` name for tachiyomix's keys; extensions built against the keiyoushi
         * preview stub put strings, kept as given and matched to a tracker by name when shown.
         */
        private fun trackersOf(manga: SManga): Map<String, String> {
            val ids = linkedMapOf<String, String>()
            (manga.trackers as Map<*, *>).forEach { (key, id) ->
                val name = when (key) {
                    is SManga.Tracker -> key.name
                    is String -> key.trim()
                    else -> null
                }
                val value = (id as? String)?.trim()
                if (!name.isNullOrEmpty() && !value.isNullOrEmpty()) ids.putIfAbsent(name, value)
            }
            return ids
        }

        /** The source's rating, else the percentile `score` of tachiyomix 1.7.0-pr1 and the keiyoushi preview stub. */
        @Suppress("DEPRECATION")
        private fun ratingOf(manga: SManga): Rating? {
            val rating = manga.rating?.takeIf { it.score in 0..100 }
            val score = rating?.score ?: manga.score?.takeIf { it in 0..100 } ?: return null
            return Rating(score = score, votes = rating?.votes?.takeIf { it >= 0 })
        }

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
    val note: String? = null,
    val thumbnail: Thumbnail? = null,
) {
    /** [aspectRatio]: width divided by height, as the source gave it. */
    @Serializable
    data class Thumbnail(val url: String, val aspectRatio: Double = 1.0)

    val isEmpty: Boolean get() = this == EMPTY

    /** Locked, or Scheduled and not yet unlocked at [now] (epoch milliseconds). */
    fun isLocked(now: Long): Boolean = when (access) {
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
            thumbnail = chapter.thumbnail?.let {
                Thumbnail(it.url.trim(), it.aspectRatio)
            }?.takeIf { isWebUrl(it.url) },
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

/** Width divided by height of a chapter thumbnail as shown: the lib's contract clamps it to 0.5..2.0. */
internal fun thumbnailAspect(aspectRatio: Double): Float =
    if (aspectRatio.isFinite() && aspectRatio > 0) aspectRatio.coerceIn(0.5, 2.0).toFloat() else 1f

/** The tracker's name as it writes it. */
internal val SManga.Tracker.title: String
    get() = when (this) {
        SManga.Tracker.AniList -> "AniList"
        SManga.Tracker.Bangumi -> "Bangumi"
        SManga.Tracker.Comick -> "Comick"
        SManga.Tracker.Hikka -> "Hikka"
        SManga.Tracker.Kitsu -> "Kitsu"
        SManga.Tracker.MangaBaka -> "MangaBaka"
        SManga.Tracker.MangaUpdates -> "MangaUpdates"
        SManga.Tracker.MyAnimeList -> "MyAnimeList"
        SManga.Tracker.Shikimori -> "Shikimori"
        SManga.Tracker.AnimePlanet -> "Anime-Planet"
        SManga.Tracker.NovelUpdates -> "NovelUpdates"
    }

/** The tracker's page for the series with [id], or null for an id that can't be one path segment. */
internal fun trackerUrl(tracker: SManga.Tracker, id: String): String? {
    val key = id.trim()
    if (key.isEmpty() || key.any { it == '/' || it == '?' || it == '#' || it.isWhitespace() }) return null
    val url = when (tracker) {
        SManga.Tracker.AniList -> "https://anilist.co/manga/$key"
        SManga.Tracker.Bangumi -> "https://bgm.tv/subject/$key"
        SManga.Tracker.Comick -> "https://comick.io/comic/$key"
        SManga.Tracker.Hikka -> "https://hikka.io/manga/$key"
        SManga.Tracker.Kitsu -> "https://kitsu.app/manga/$key"
        SManga.Tracker.MangaBaka -> "https://mangabaka.org/$key"
        // Old numeric ids only open on the old page; newer ones are base 36
        SManga.Tracker.MangaUpdates -> if (key.all(Char::isDigit)) {
            "https://www.mangaupdates.com/series.html?id=$key"
        } else {
            "https://www.mangaupdates.com/series/$key"
        }
        SManga.Tracker.MyAnimeList -> "https://myanimelist.net/manga/$key"
        SManga.Tracker.Shikimori -> "https://shikimori.io/mangas/$key"
        SManga.Tracker.AnimePlanet -> "https://www.anime-planet.com/manga/$key"
        SManga.Tracker.NovelUpdates -> "https://www.novelupdates.com/series/$key"
    }
    return url.takeIf(::isWebUrl)
}
