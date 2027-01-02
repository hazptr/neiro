package neiro.track

import tachiyomi.domain.manga.model.MangaTracker

/** The ids a series is known by: what its [source] names, and the entries it is [linked] to, which count as much. */
class SeriesIds(source: Map<MangaTracker, String>, val linked: Map<MangaTracker, String>) {
    /**
     * Whether it is linked to another entry than its source names, which takes it for another series then. An entry on
     * Comick needn't have the id sources give.
     */
    val areOfTwo: Boolean = SameSeries.differ(source, linked - MangaTracker.Comick)

    /** Those its source names, none when they are of another series. */
    val named: Map<MangaTracker, String> = if (areOfTwo) emptyMap() else source

    /** All that lead to it. */
    val all: Map<MangaTracker, String> = named + linked
}
