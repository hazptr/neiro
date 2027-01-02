package neiro.track

import app.cash.sqldelight.db.SqlCursor
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.serialization.json.Json
import neiro.chapters.toChapterNumber
import neiro.data.db.NeiroDb
import neiro.data.db.NeiroTables
import neiro.details.sourceTitle
import neiro.names.SeriesName
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaTracker
import tachiyomi.domain.track.model.Track
import tachiyomi.domain.track.repository.TrackRepository
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days

/**
 * Which entry of MangaBaka a series is, by the ids that lead to it ([ids]) or by its name ([byName]), and how that is
 * known.
 *
 * Nobody else asks MangaBaka for what the app does by itself, and it never does for a series that [is hidden][isHidden]
 * or while the user doesn't want it: then an answer is null, which isn't "it knows none" and isn't kept as that. What
 * it can't be asked throws, and isn't kept either. An answer holds 30 days, as long as what it was about is the same.
 */
class Identity internal constructor(
    private val db: NeiroDb,
    private val tracks: TrackRepository,
    private val catalog: Catalog,
    private val answers: TrackingAnswers,
    private val wishes: Wishes,
    private val proofs: LinkProofs,
    private val isHidden: suspend (Manga) -> Boolean,
) {
    /** How long MangaBaka wants to be left alone. */
    val restsFor: Duration get() = catalog.restsFor

    /** Whether MangaBaka may be asked about [manga] without the user doing it. */
    suspend fun mayAsk(manga: Manga): Boolean = mayAsk(manga, isHisWord = false)

    /** As above, or as [his word][isHisWord]: he tapped Track for this series, and knows that it is hidden. */
    private suspend fun mayAsk(manga: Manga, isHisWord: Boolean): Boolean =
        answers.matchesWithMangaBaka() && (isHisWord || !isHidden(manga))

    // By its ids

    /** The ids that lead to [manga], on whatever tracker. */
    suspend fun idsOf(manga: Manga): SeriesIds = idsOf(manga, tracks.getTracksByMangaId(manga.id))

    /** As above, with the [links] it has. */
    fun idsOf(manga: Manga, links: List<Track>): SeriesIds {
        val by = proofs.of(manga, links).mapNotNull { (id, proof) -> links.find { it.trackerId == id }?.to(proof) }
            .mapNotNull { (link, proof) -> EntryIds.of(link)?.let { it.first to proof } }.toMap()
        return SeriesIds(EntryIds.named(manga), links.mapNotNull(EntryIds::of).toMap(), by)
    }

    /** The [ids] of a series: those its source names, and the others an entry has that is the series by the [proof]. */
    class Work(
        private val named: Map<MangaTracker, String>,
        found: Map<MangaTracker, String>,
        private val proof: Proof,
    ) {
        val ids: Map<MangaTracker, String> = found + named

        fun isNamed(site: MangaTracker): Boolean = site in named

        fun proofOn(site: MangaTracker): Proof = if (isNamed(site)) Proof.SOURCE_ID else proof
    }

    /**
     * The ids of [manga]: with those MangaBaka has, if it is needed for any of [wanted] and may be asked. That is so for a
     * hidden series only as [his word][isHisWord], a tap on Track for this one.
     */
    suspend fun ids(manga: Manga, wanted: Set<MangaTracker>, isHisWord: Boolean): Work {
        val ids = idsOf(manga)
        val isNamed = wanted.none { it !in ids.named && it in CatalogSite.TRACKERS }
        val found = if (isNamed) null else foundBy(manga, ids, isHisWord)
        return Work(ids.named, found.orEmpty(), ids.proofOf(found.orEmpty()))
    }

    /** What MangaBaka has for the [ids] of [manga], null when it may not be asked and wasn't. */
    private suspend fun foundBy(manga: Manga, ids: SeriesIds, isHisWord: Boolean): Map<MangaTracker, String>? {
        if (!answers.matchesWithMangaBaka() || !ids.canBeAsked) return null
        val kept = keptOf("WHERE manga_id = ?", manga.id).of(manga, ids)
        if (kept != null || !mayAsk(manga, isHisWord)) return kept
        val found = catalog.entryBy(ids.all)?.ids.orEmpty()
        db.transaction {
            db.execute("DELETE FROM $BY_ID WHERE manga_id = ? OR at < ?", manga.id, oldest())
            db.execute(
                "INSERT INTO $BY_ID(manga_id, about, ids, at) SELECT id, ?, ?, ? FROM manga WHERE id = ?",
                aboutOf(ids, found),
                Json.encodeToString(found),
                now(),
                manga.id,
            )
            db.changed(NeiroTables.SeriesWork)
        }
        return found
    }

    /** Whether MangaBaka has what there is to know of [manga] by an id, and needn't be asked by its name. */
    suspend fun isKnownById(manga: Manga): Boolean = answers.matchesWithMangaBaka() && idsOf(manga).canBeAsked

    /** Whether MangaBaka was asked by the ids of [manga], and its answer still holds. */
    suspend fun hasAnswer(manga: Manga): Boolean =
        keptOf("WHERE manga_id = ?", manga.id).of(manga, idsOf(manga)) != null

    /** The trackers on [sites] an entry may have ids for, by this [proof], as far as that is known without asking. */
    class Reach(val sites: Set<MangaTracker>, val proof: Proof)

    /** Where the [ids] of [manga] lead beside the trackers they are of, by themselves or as [his word][isHisWord]. */
    suspend fun reachOf(manga: Manga, ids: SeriesIds, isHisWord: Boolean): Reach =
        keptOf("WHERE manga_id = ?", manga.id).reachOf(manga, ids, mayAsk(manga, isHisWord))

    /** As [reachOf], for many that may all be asked about. */
    suspend fun reaches(): (Manga, SeriesIds) -> Reach {
        val kept = keptOf("")
        val isAsked = answers.matchesWithMangaBaka()
        return { manga, ids -> kept.reachOf(manga, ids, isAsked) }
    }

    private fun Map<Long, Found>.reachOf(manga: Manga, ids: SeriesIds, mayAsk: Boolean): Reach {
        val found = if (answers.matchesWithMangaBaka() && ids.canBeAsked) of(manga, ids) else null
        return when {
            found != null -> Reach(found.keys, ids.proofOf(found))
            mayAsk && ids.canBeAsked -> Reach(CatalogSite.TRACKERS, ids.proof)
            else -> Reach(emptySet(), Proof.NAME)
        }
    }

    /** What MangaBaka said to the ids [about]. */
    private class Found(val about: Int, val ids: Map<MangaTracker, String>)

    private fun Map<Long, Found>.of(manga: Manga, ids: SeriesIds): Map<MangaTracker, String>? =
        get(manga.id)?.takeIf { it.about == aboutOf(ids, it.ids) }?.ids

    private suspend fun keptOf(where: String, vararg args: Any?): Map<Long, Found> = db.query(
        "SELECT manga_id, about, ids FROM (SELECT * FROM $BY_ID WHERE at >= ?) $where",
        oldest(),
        *args,
    ) { getLong(0)!! to Found(getLong(1)!!.toInt(), Json.decodeFromString(getString(2)!!)) }.toMap()

    /** What of [ids] the answer [found] doesn't say itself: one that is linked by it is no news. */
    private fun aboutOf(ids: SeriesIds, found: Map<MangaTracker, String>): Int =
        ids.all.filter { (site, id) -> found[site] != id }.mapKeys { it.key.key }.hashCode()

    // By its name

    /** The comics MangaBaka has under the name of [manga], and how each may be it; null when it may not be asked. */
    suspend fun byName(manga: Manga): List<Match>? {
        knownByName(manga)?.let { return it }
        if (!mayAsk(manga)) return null
        for (title in titlesOf(manga)) {
            val found = named(title)
            if (found.isNotEmpty()) return keep(manga, found)
        }
        return keep(manga, othersOf(manga).flatMap { named(it) }.distinctBy { it.id })
    }

    private suspend fun named(title: String): List<CatalogEntry> = SameSeries.named(title, catalog.called(title))

    /** What [byName] gave before, null when that is nothing or too long ago. */
    suspend fun knownByName(manga: Manga): List<Match>? = db.queryOne(
        "SELECT matches FROM $BY_NAME WHERE manga_id = ? AND name = ? AND at >= ?",
        manga.id,
        aboutOf(manga),
        oldest(),
    ) { matches() }

    /** What is known of the name of [manga], now and whenever that changes. */
    fun answersByName(manga: Manga): Flow<List<Match>> =
        db.followed(BY_NAME).mapNotNull { knownByName(manga) }.distinctUntilChanged()

    /** The user searched for the name of [manga] himself, and MangaBaka [found] these: nobody has to ask that again. */
    suspend fun heard(manga: Manga, found: List<CatalogEntry>) {
        if (!mayAsk(manga)) return
        // Without one it may still have it by another name
        val named = titlesOf(manga).map { SameSeries.named(it, found) }.find { it.isNotEmpty() } ?: return
        val _ = keep(manga, named)
    }

    /** What [manga] is called here, then at its source, where the user gave it another title. */
    private fun titlesOf(manga: Manga): List<String> =
        listOf(manga.title, manga.sourceTitle).distinctBy(SeriesName::key)

    /** Its other names, which are asked for only where MangaBaka has nothing by [titlesOf]: each is a request. */
    private fun othersOf(manga: Manga): List<String> {
        val titles = titlesOf(manga).mapTo(HashSet(), SeriesName::key)
        return SeriesName.all(manga).filter { SeriesName.key(it) !in titles }.take(MOST_NAMES)
    }

    private suspend fun keep(manga: Manga, named: List<CatalogEntry>): List<Match> {
        val isNot = wishes.asked(manga).isNot
        val matches = SameSeries.judged(factsOf(manga), named.filter { "${it.id}" !in isNot })
        db.transaction {
            db.execute("DELETE FROM $BY_NAME WHERE manga_id = ? OR at < ?", manga.id, oldest())
            db.execute(
                "INSERT INTO $BY_NAME(manga_id, name, matches, at) SELECT id, ?, ?, ? FROM manga WHERE id = ?",
                aboutOf(manga),
                Json.encodeToString(matches),
                now(),
                manga.id,
            )
            db.changed(NeiroTables.TitleMatch)
        }
        return matches
    }

    private suspend fun factsOf(manga: Manga): SameSeries.Facts {
        val numbers = db.query("SELECT remote_number FROM chapter WHERE manga_id = ?", manga.id) {
            getString(0).toChapterNumber()
        }
        return SameSeries.Facts(
            called = listOf(manga.title, manga.sourceTitle),
            people = peopleOf(manga),
            genres = manga.genre.orEmpty(),
            ids = idsOf(manga).all,
            chapter = numbers.maxOrNull()?.toInt()?.takeIf { it > 0 },
        )
    }

    private fun peopleOf(manga: Manga): List<String> = listOfNotNull(manga.author, manga.artist)

    /** What an answer by the name of [manga] is kept under: with other names, or once it isn't one of them, it is asked again. */
    private fun aboutOf(manga: Manga): String = listOf(
        (titlesOf(manga) + othersOf(manga)).map(SeriesName::key),
        People.of(peopleOf(manga)).sorted(),
        wishes.asked(manga).isNot.sorted(),
    ).joinToString("\n")

    private fun SqlCursor.matches(): List<Match> = Json.decodeFromString(getString(0)!!)

    private fun now(): Long = Clock.System.now().toEpochMilliseconds()

    private fun oldest(): Long = now() - FRESH.inWholeMilliseconds

    private companion object {
        val FRESH = 30.days
        const val MOST_NAMES = 5
        val BY_ID = NeiroTables.SeriesWork.name
        val BY_NAME = NeiroTables.TitleMatch.name
    }
}
