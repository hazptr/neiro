package neiro.track

import eu.kanade.tachiyomi.data.track.model.TrackSearch
import neiro.names.SeriesName
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaTracker

/** Which entry a series is, or none when that isn't sure: a wrong one ends up on the user's public lists. */
object SameSeries {

    /** The one of [found] with an id of the series, when it has none that speaks against [known], the series' ids. */
    fun byId(known: Map<MangaTracker, String>, found: List<MangaBakaCatalog.Entry>): MangaBakaCatalog.Entry? =
        found.singleOrNull()?.takeIf { it.type in COMICS && fits(it, known) }

    /**
     * The one of [found] with a name and an author of [manga]. Without an author it's none: short titles that match a single
     * entry were too often another series.
     */
    fun byName(manga: Manga, found: List<TrackSearch>): TrackSearch? {
        val series = Known(manga)
        return found.singleOrNull {
            it.publishing_type.lowercase() in COMICS && series.hasName(it) && series.hasAuthor(it)
        }
    }

    /** [found] for [manga]'s own name: what has one of its names first, then its author's, novels last. */
    fun ordered(manga: Manga, found: List<TrackSearch>): List<TrackSearch> {
        val series = Known(manga)
        return found.sortedWith(
            compareBy({
                "novel" in it.publishing_type.lowercase()
            }, { !series.hasName(it) }, { !series.hasAuthor(it) }),
        )
    }

    private class Known(manga: Manga) {
        private val names = SeriesName.all(manga).mapTo(HashSet(), SeriesName::key)
        private val people = people(listOfNotNull(manga.author, manga.artist))

        fun hasName(entry: TrackSearch) = SeriesName.key(entry.title) in names

        fun hasAuthor(entry: TrackSearch) = people(entry.authors + entry.artists).any { it in people }
    }

    private fun fits(entry: MangaBakaCatalog.Entry, known: Map<MangaTracker, String>): Boolean {
        val ids = entry.ids
        return known.none { (tracker, id) -> ids[tracker]?.let { it != id } == true }
    }

    /** Who [credits] name, each written the same whatever the order of the names and the spelling of long vowels. */
    private fun people(credits: List<String>): Set<String> =
        credits.flatMap { it.split(BETWEEN_PEOPLE) }.mapNotNullTo(HashSet()) { person ->
            person.split(' ', '-', '.').map { SeriesName.key(it).replace(LONG_VOWEL, "$1") }
                .filter { it.isNotBlank() }
                .sorted()
                .joinToString("")
                .ifEmpty { null }
        }

    private val COMICS = setOf("manga", "manhwa", "manhua", "oel")
    private val BETWEEN_PEOPLE = Regex("""[,;/&、，]""")
    private val LONG_VOWEL = Regex("""([ou])[ou]""")
}
