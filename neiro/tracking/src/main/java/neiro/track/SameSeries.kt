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

    /**
     * What is known of a series here: what it is [called], the [people] who made it, its [genres], the [ids] that lead to it,
     * and the number of its last [chapter].
     */
    class Facts(
        val called: List<String>,
        val people: List<String>,
        val genres: List<String>,
        val ids: Map<MangaTracker, String>,
        val chapter: Int?,
    )

    /** How each of [found], the entries with the name of [series], may be that one, and what speaks against it. */
    fun judged(series: Facts, found: List<CatalogEntry>): List<Match> {
        val people = People.of(series.people)
        val byThem = found.filter { entry -> People.of(entry.people).any { it in people } }
        // Another of that name may be theirs too, where it doesn't say
        val isOne = byThem.size == 1 && found.none { it !in byThem && it.people.isEmpty() }
        return found.map { entry ->
            val chapters = entry.chapters?.let { there -> series.chapter?.let { Match.Chapters(it, there) } }
            val isByAuthor = entry in byThem
            val doubt = doubtOf(series, entry, chapters)
            val isBorneOut = chapters != null && chapters.there >= FEW_CHAPTERS
            Match.of(entry).copy(
                isByAuthor = isByAuthor,
                doubt = doubt,
                proof = if (isByAuthor && isOne && isBorneOut && doubt == null) Proof.NAME_AND_AUTHOR else Proof.NAME,
                chapters = chapters,
            )
        }
    }

    private fun doubtOf(series: Facts, entry: CatalogEntry, chapters: Match.Chapters?): Doubt? = when {
        differ(entry.ids, series.ids) -> Doubt.LINKED

        else -> Doubt.between(series.called, series.genres, entry.title.orEmpty(), entry.genres.orEmpty())
            ?: Doubt.AUTHOR.takeIf { People.areOthers(series.people, entry.people) }
            ?: Doubt.CHAPTERS.takeIf { chapters != null && isFar(chapters) }
    }

    /** Where there are only a few, that there are fewer here tells nothing. */
    private fun isFar(chapters: Match.Chapters): Boolean = chapters.here > chapters.there * 1.5 + 3 ||
        (chapters.there >= FEW_CHAPTERS && chapters.here < chapters.there / 4.0)

    /** The one of [found], the entries with the name of a series, that may be it; null where there are several. */
    fun theOne(found: List<Match>): Match? =
        found.singleOrNull() ?: found.singleOrNull { it.proof == Proof.NAME_AND_AUTHOR }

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

    /** With fewer there the count tells nothing of a series. */
    private const val FEW_CHAPTERS = 10
    private val COMICS = setOf("manga", "manhwa", "manhua", "oel")
}
