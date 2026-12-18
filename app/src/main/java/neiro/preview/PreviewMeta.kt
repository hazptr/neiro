package neiro.preview

import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import tachiyomi.domain.chapter.model.Chapter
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
    /** `SManga.ContentRating` by name. */
    val contentRating: String? = null,
    val rating: Rating? = null,
    val readingMode: String? = null,
    /** Tracker ids by `SManga.Tracker` name. */
    val trackers: Map<String, String> = emptyMap(),
    /** The source's `externalLinks`, one per URL. */
    val links: List<Link> = emptyList(),
    val stats: Stats? = null,
    /** The source's `extraInfo`: labelled facts with no property of their own. */
    val extraInfo: List<ExtraInfo> = emptyList(),
) {
    /** A percentile [score], 0 to 100, from [votes] ratings if known. */
    @Serializable
    data class Rating(val score: Int, val votes: Int? = null)

    /** The source's counts; each null when unknown. */
    @Serializable
    data class Stats(val views: Long? = null, val likes: Long? = null, val followers: Long? = null)

    @Serializable
    data class ExtraInfo(val label: String, val value: String)

    /** [language]: BCP 47 tag of the linked edition, when the source gives one. */
    @Serializable
    data class Link(val label: String, val url: String, val language: String? = null)

    /** Nothing a source set: what an app-side [SManga] holds when the extension doesn't use the preview members. */
    val isEmpty: Boolean get() = this == MangaMeta()

    /** The tracker chips, in the lib's order, each with its page. */
    val shownTrackers: List<Link>
        get() = SManga.Tracker.entries.mapNotNull { tracker ->
            trackers[tracker.name]?.let { Link(tracker.title, trackerUrl(tracker, it).orEmpty()) }
        }

    /** The content rating to show, as a `SManga.ContentRating` name; null when unknown. */
    val shownContentRating: String?
        get() = contentRating?.takeIf { it in SHOWN_CONTENT_RATINGS }

    companion object {
        /** What [manga] carries; values that break the lib's contract are dropped. */
        fun of(manga: SManga): MangaMeta = MangaMeta(
            altTitles = manga.altTitles.map(String::trim).filter(String::isNotEmpty)
                .distinctBy(String::lowercase)
                .filterNot { it.equals(manga.titleOrNull(), ignoreCase = true) },
            language = manga.language?.trim()?.takeIf(LANGUAGE_TAG::matches),
            originalLanguage = manga.originalLanguage?.trim()?.takeIf(LANGUAGE_TAG::matches),
            contentRating = manga.contentRating?.name,
            rating = ratingOf(manga),
            readingMode = manga.readingMode?.name,
            banner = manga.banner?.trim()?.takeIf(::isWebUrl),
            trackers = trackersOf(manga),
            links = manga.externalLinks
                .filter { it.label.isNotBlank() && isWebUrl(it.url) }
                .map { Link(it.label.trim(), it.url, it.language?.takeIf(LANGUAGE_TAG::matches)) }
                .distinctBy { it.url },
            stats = manga.stats.let {
                Stats(count(it.views), count(it.likes), count(it.followers))
            }.takeUnless { it == Stats() },
            extraInfo = manga.extraInfo
                .map { ExtraInfo(it.label.trim(), it.value.trim()) }
                .filter { it.label.isNotEmpty() && it.value.isNotEmpty() }
                .distinct(),
        )

        /** Tracker ids by `SManga.Tracker` name; blank ids and keys of other types are dropped. */
        private fun trackersOf(manga: SManga): Map<String, String> = (manga.trackers as Map<*, *>).entries
            .mapNotNull { (key, id) ->
                val tracker = key as? SManga.Tracker ?: return@mapNotNull null
                (id as? String)?.trim()?.takeIf(String::isNotEmpty)?.let { tracker.name to it }
            }
            .toMap()

        private fun ratingOf(manga: SManga): Rating? {
            val rating = manga.rating?.takeIf { it.score in 0..100 } ?: return null
            return Rating(score = rating.score, votes = rating.votes?.takeIf { it >= 0 })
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
    val stats: Stats? = null,
    /** Stored under its old name, so rows and backups written before the rename still read. */
    @SerialName("backgroundMusic")
    val hasMusic: Boolean = false,
) {
    /** [aspectRatio]: width divided by height, as the source gave it. */
    @Serializable
    data class Thumbnail(val url: String, val aspectRatio: Double = 1.0)

    /** The source's counts; each null when unknown. */
    @Serializable
    data class Stats(val views: Long? = null, val likes: Long? = null)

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
            number = chapter.number?.let(::known),
            volume = chapter.volume?.let(::known),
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
            stats = chapter.stats.let { Stats(count(it.views), count(it.likes)) }.takeUnless { it == Stats() },
            hasMusic = chapter.hasMusic,
        )
    }
}

/** A chapter or volume number as stored: blank and the lib's "nan" (unknown) count as missing. */
private fun known(value: String): String? = value.trim().takeUnless { it.isEmpty() || it == Chapter.NAN }

/** A count as stored: negative ones break the lib's contract and count as unknown. */
private fun count(value: Long?): Long? = value?.takeIf { it >= 0 }

private val SHOWN_CONTENT_RATINGS = setOf("Everyone", "Teen", "Mature", "Adults")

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
