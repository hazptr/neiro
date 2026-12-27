package neiro.track

import tachiyomi.domain.manga.model.MangaTracker

/** Which catalog entry a series is by its ids, or none when that isn't sure: a wrong one ends up on the user's public lists. */
object SameSeries {

    /** The one of [found] with an id of the series, when it has none that speaks against [known], the series' ids. */
    fun byId(known: Map<MangaTracker, String>, found: List<MangaBakaCatalog.Entry>): MangaBakaCatalog.Entry? =
        found.singleOrNull()?.takeIf { it.type in COMICS && fits(it, known) }

    private fun fits(entry: MangaBakaCatalog.Entry, known: Map<MangaTracker, String>): Boolean {
        val ids = entry.ids
        return known.none { (tracker, id) -> ids[tracker]?.let { it != id } == true }
    }

    private val COMICS = setOf("manga", "manhwa", "manhua", "oel")
}
