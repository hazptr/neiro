package neiro.track

import neiro.trackers.siteOf
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaTracker
import tachiyomi.domain.track.model.Track

/** How trackers name their entries: most by a number, some by a word in the address. */
object EntryIds {

    /** The id of the entry [remoteId] at [url] on [site]. */
    fun of(site: MangaTracker, remoteId: Long, url: String): String =
        if (isWord(site)) url.trimEnd('/').substringAfterLast('/') else "$remoteId"

    /** The tracker of [link] and the id of its entry, null for one that links by itself. */
    fun of(link: Track): Pair<MangaTracker, String>? =
        siteOf(link.trackerId)?.let { it to of(it, link.remoteId, link.remoteUrl) }

    /** The ids the source of [manga] names, in the form of [CatalogEntry.ids]. */
    fun named(manga: Manga): Map<MangaTracker, String> =
        manga.trackers.mapValues { (site, id) -> formOf(site, id.trim()) }.filter { (site, id) -> isId(site, id) }

    /** The trackers of those of [links] that lead to the entry the source of [manga] names there. */
    fun bySource(manga: Manga, links: List<Track>): Set<Long> {
        val named = named(manga)
        return links.filter { link -> of(link)?.let { (site, id) -> named[site] == id } == true }
            .mapTo(HashSet()) { it.trackerId }
    }

    /** [id], as a source names it, in the form of [CatalogEntry.ids]: MangaUpdates' links have it in base 36. */
    internal fun formOf(site: MangaTracker, id: String): String = if (site == MangaTracker.MangaUpdates) {
        (id.toLongOrNull() ?: id.toLongOrNull(CatalogSite.BASE_36))?.toString() ?: id
    } else {
        id
    }

    /** Whether [id] can be one on [site]. */
    fun isId(site: MangaTracker, id: String): Boolean =
        if (site in NUMBERED) id.toIntOrNull() != null else id.isNotEmpty()

    fun isWord(site: MangaTracker): Boolean = site in WORDS

    private val NUMBERED = setOf(
        MangaTracker.AniList,
        MangaTracker.MyAnimeList,
        MangaTracker.Shikimori,
        MangaTracker.Bangumi,
        MangaTracker.MangaBaka,
    )
    private val WORDS = setOf(MangaTracker.AnimePlanet, MangaTracker.Hikka, MangaTracker.Comick)
}
