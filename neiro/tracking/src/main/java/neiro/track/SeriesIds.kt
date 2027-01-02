package neiro.track

import tachiyomi.domain.manga.model.MangaTracker

/** The ids a series is known by: what its [source] names, and the entries it is [linked] to, which count as
 * much as their [proofs], and else as the user's own. */
class SeriesIds(
    source: Map<MangaTracker, String>,
    val linked: Map<MangaTracker, String>,
    private val proofs: Map<MangaTracker, Proof> = emptyMap(),
) {
    /**
     * Whether it is linked to another entry than its source names, which takes it for another series then. An entry on
     * Comick needn't have the id sources give.
     */
    val areOfTwo: Boolean = SameSeries.differ(source, linked - MangaTracker.Comick)

    /** Those its source names, none when they are of another series. */
    val named: Map<MangaTracker, String> = if (areOfTwo) emptyMap() else source

    /** All that lead to it. */
    val all: Map<MangaTracker, String> = named + linked

    /** Whether MangaBaka can be asked by any of them. */
    val canBeAsked: Boolean get() = all.keys.any { it in CatalogSite.ASKED_BY }

    /** How sure the best of those is that MangaBaka can be asked by. */
    val proof: Proof get() = all.keys.filter { it in CatalogSite.ASKED_BY }.minOfOrNull(::proofOf) ?: Proof.NAME

    /**
     * How it is known that the entry with the ids [found], which these led to, is the series: as well as of the best of
     * these that it has too, and never better.
     */
    fun proofOf(found: Map<MangaTracker, String>): Proof {
        val same = all.filter { (tracker, id) -> found[tracker] == id }.keys
        return same.minOfOrNull(::proofOf) ?: all.keys.maxOfOrNull(::proofOf) ?: Proof.NAME
    }

    private fun proofOf(tracker: MangaTracker): Proof =
        if (tracker in named) Proof.SOURCE_ID else proofs[tracker] ?: Proof.HIS
}
