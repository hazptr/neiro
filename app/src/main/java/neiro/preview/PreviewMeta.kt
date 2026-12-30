package neiro.preview

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.ExternalLink
import tachiyomi.domain.manga.model.ExtraInfo
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaRating
import tachiyomi.domain.manga.model.MangaTracker

/*
 * What the series page shows of the tachiyomix 1.7 members Mihon stores on its own Manga and Chapter: values that
 * break the lib's contract are left out here, at display time.
 */

/** Other titles: trimmed, each once whatever its case, without the series' own title. */
internal val Manga.shownAltTitles: List<String>
    get() = altTitles.map(String::trim).filter(String::isNotEmpty)
        .distinctBy(String::lowercase)
        .filterNot { it.equals(title, ignoreCase = true) }

/** The banner, when it is a web URL. */
internal val Manga.shownBanner: String?
    get() = banner?.trim()?.takeIf(::isWebUrl)

/** The source's links with a label and a web URL, one per URL. */
internal val Manga.shownLinks: List<ExternalLink>
    get() = externalLinks
        .filter { it.label.isNotBlank() && isWebUrl(it.url) }
        .map { ExternalLink(it.label.trim(), it.url, it.language?.takeIf(LANGUAGE_TAG::matches)) }
        .distinctBy { it.url }

/** The tracker chips, in the lib's order, each with its page (empty when Neiro knows none for the id). */
internal val Manga.shownTrackers: List<ExternalLink>
    get() = MangaTracker.entries.mapNotNull { tracker ->
        trackers[tracker]?.trim()?.takeIf(String::isNotEmpty)?.let {
            ExternalLink(tracker.title, trackerUrl(tracker, it).orEmpty())
        }
    }

/** [links] without those to the trackers the series is [linked] on: the tracking sheet opens these. */
internal fun Manga.untracked(links: List<ExternalLink>, linked: Set<MangaTracker>): List<ExternalLink> {
    val names = linked.map { it.title }
    val pages = linked.mapNotNull { tracker -> trackers[tracker]?.let { trackerUrl(tracker, it) } }
    return links.filterNot { link -> link.url in pages || names.any { it.equals(link.label, ignoreCase = true) } }
}

/** The source's labelled facts, trimmed, without blank ones and repeats. */
internal val Manga.shownExtraInfo: List<ExtraInfo>
    get() = extraInfo
        .map { ExtraInfo(it.label.trim(), it.value.trim()) }
        .filter { it.label.isNotEmpty() && it.value.isNotEmpty() }
        .distinct()

/** The score; sources send 0 for a series nobody has scored. */
internal val Manga.shownRating: MangaRating?
    get() = rating?.shown

internal val MangaRating.shown: MangaRating?
    get() = takeIf { it.score in 1..100 && it.votes != 0 }

internal val Manga.shownOriginalLanguage: String?
    get() = originalLanguage?.trim()?.takeIf(LANGUAGE_TAG::matches)

internal val Manga.shownLanguage: String?
    get() = language?.trim()?.takeIf(LANGUAGE_TAG::matches)

/** A chapter or volume number as shown: blank and the lib's "nan" (unknown) count as missing. */
internal fun knownNumber(value: String?): String? = value?.trim()?.takeUnless { it.isEmpty() || it == Chapter.NAN }

internal val LANGUAGE_TAG = Regex("[A-Za-z]{2,3}(-[A-Za-z0-9]{1,8})*")

/** Tags that name no single language. */
internal val NO_LANGUAGE = setOf("all", "mul", "und", "other", "zxx")

/** [value] trimmed when it is a tag that names one language (not "all" or "und"), else null. */
internal fun languageTag(value: String?): String? {
    // Nearly all are like "en", and every chapter of a series is asked for its own
    if (value != null && value.length == 2 && value.all { it in 'a'..'z' }) return value
    return value?.trim()?.takeIf { LANGUAGE_TAG.matches(it) && it.lowercase() !in NO_LANGUAGE }
}

/** Whether two tags name one language, whatever its script or region. */
internal fun isSameLanguage(tag: String, other: String): Boolean =
    tag.substringBefore('-').equals(other.substringBefore('-'), ignoreCase = true)

/** Whether [url] is an http(s) one, by the rules it is loaded with: sources leave spaces in them. */
internal fun isWebUrl(url: String): Boolean = url.toHttpUrlOrNull() != null

/** The tracker's name as it writes it. */
internal val MangaTracker.title: String
    get() = when (this) {
        MangaTracker.AniList -> "AniList"
        MangaTracker.Bangumi -> "Bangumi"
        MangaTracker.Comick -> "Comick"
        MangaTracker.Hikka -> "Hikka"
        MangaTracker.Kitsu -> "Kitsu"
        MangaTracker.MangaBaka -> "MangaBaka"
        MangaTracker.MangaUpdates -> "MangaUpdates"
        MangaTracker.MyAnimeList -> "MyAnimeList"
        MangaTracker.Shikimori -> "Shikimori"
        MangaTracker.AnimePlanet -> "Anime-Planet"
        MangaTracker.NovelUpdates -> "NovelUpdates"
    }

/** The tracker's page for the series with [id], or null for an id that can't be one path segment. */
internal fun trackerUrl(tracker: MangaTracker, id: String): String? {
    val key = id.trim()
    if (key.isEmpty() || key.any { it == '/' || it == '?' || it == '#' || it.isWhitespace() }) return null
    val url = when (tracker) {
        MangaTracker.AniList -> "https://anilist.co/manga/$key"

        MangaTracker.Bangumi -> "https://bgm.tv/subject/$key"

        MangaTracker.Comick -> "https://comick.io/comic/$key"

        MangaTracker.Hikka -> "https://hikka.io/manga/$key"

        MangaTracker.Kitsu -> "https://kitsu.app/manga/$key"

        MangaTracker.MangaBaka -> "https://mangabaka.org/$key"

        // Old numeric ids only open on the old page; newer ones are base 36
        MangaTracker.MangaUpdates -> if (key.all(Char::isDigit)) {
            "https://www.mangaupdates.com/series.html?id=$key"
        } else {
            "https://www.mangaupdates.com/series/$key"
        }

        MangaTracker.MyAnimeList -> "https://myanimelist.net/manga/$key"

        MangaTracker.Shikimori -> "https://shikimori.io/mangas/$key"

        MangaTracker.AnimePlanet -> "https://www.anime-planet.com/manga/$key"

        MangaTracker.NovelUpdates -> "https://www.novelupdates.com/series/$key"
    }
    return url.takeIf(::isWebUrl)
}
