package neiro.track

import tachiyomi.domain.manga.model.MangaTracker
import kotlin.time.Duration

/**
 * MangaBaka's catalog: series by what they are called, and the ids each has on the trackers. An empty list is its answer;
 * it throws when there is none. Whoever asks says that it may be: [Identity] for what the app does by itself, and the user
 * for what he searches.
 */
interface Catalog {

    /** How long it wants to be left alone. */
    val restsFor: Duration

    /** The entries that are called [title], by any of their names; it may have others among them. */
    suspend fun called(title: String): List<CatalogEntry>

    /** The entries with [id] on [tracker], in the form of [CatalogEntry.ids]. */
    suspend fun byId(tracker: MangaTracker, id: String): List<CatalogEntry>
}

/** The entry the ids [known] of a series lead to, null without one or when it speaks against any of them. */
suspend fun Catalog.entryBy(known: Map<MangaTracker, String>): CatalogEntry? {
    // By its own id first: the entry that one was merged into has another, and would contradict it found by any other
    val order = compareBy<MangaTracker>({ it != MangaTracker.MangaBaka }, { it })
    for ((site, id) in known.filterKeys { it in CatalogSite.ASKED_BY }.toSortedMap(order)) {
        val found = byId(site, id).ifEmpty { null } ?: continue
        return SameSeries.byId(if (site == MangaTracker.MangaBaka) known - site else known, found)
    }
    return null
}
