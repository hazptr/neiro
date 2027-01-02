package neiro.track

import neiro.names.SeriesName
import tachiyomi.domain.manga.model.MangaTracker

/** Which entry a series is, or none when that isn't sure: a wrong one ends up on the user's public lists. */
object SameSeries {

    /** The one of [found] with an id of the series, when it has none that speaks against [known], the series' ids. */
    fun byId(known: Map<MangaTracker, String>, found: List<CatalogEntry>): CatalogEntry? =
        found.singleOrNull()?.takeIf { it.type in COMICS && !differ(it.ids, known) }

    /**
     * The comics of [found] called [title], by any of their names. Only one is a match to offer: of 270 series 232 had
     * one and it was right, but where the catalog lacks a series another may have its name, so the user says so.
     */
    fun named(title: String, found: List<CatalogEntry>): List<CatalogEntry> {
        if (title.isBlank()) return emptyList()
        val name = SeriesName.key(title)
        return found.filter { entry ->
            entry.type in COMICS && entry.mergedWith == null && entry.names.any { SeriesName.key(it) == name }
        }
    }

    /** Whether [one] and [other], ids on trackers, have different entries on any: they are of two series. */
    fun differ(one: Map<MangaTracker, String>, other: Map<MangaTracker, String>): Boolean =
        other.any { (tracker, id) -> one[tracker]?.let { it != id && isSameKind(tracker, it, id) } == true }

    /**
     * Whether both ids are written the same way: some sources have a name where the catalog has a number, or old ids.
     */
    private fun isSameKind(tracker: MangaTracker, one: String, other: String): Boolean {
        val (first, second) = one.toLongOrNull() to other.toLongOrNull()
        if (tracker == MangaTracker.MangaUpdates) return (first ?: 0) >= NEW_IDS && (second ?: 0) >= NEW_IDS
        return (first == null) == (second == null)
    }

    /** The ids of MangaUpdates from before its links had them in base 36 are far below. */
    private const val NEW_IDS = 1_000_000_000L
    private val COMICS = setOf("manga", "manhwa", "manhua", "oel")
}
