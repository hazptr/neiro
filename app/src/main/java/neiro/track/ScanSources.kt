package neiro.track

import dev.zacsweers.metro.Inject
import eu.kanade.tachiyomi.network.HttpException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import logcat.LogPriority
import mihon.domain.source.interactor.UpdateMangaFromRemote
import neiro.data.db.NeiroDb
import neiro.data.db.NeiroTables
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.MangaTracker
import tachiyomi.domain.source.service.SourceManager

/**
 * Has sources give the details of series again that they named no tracker id for, as the app didn't keep those once. Never
 * for one that was asked since ([SourceAsked]).
 */
@Inject
class ScanSources(
    private val db: NeiroDb,
    private val sourceManager: SourceManager,
    private val getManga: GetManga,
    private val finder: TrackFinder,
    private val said: TrackingAnswers,
    private val sourceAsked: SourceAsked,
    private val updateFromRemote: UpdateMangaFromRemote,
) {
    /**
     * Those of [series] whose source may name an id of use: it named one for another series, and that leads to a tracker
     * this one can be put on. Of a source that never named any all that are on no tracker, as one tells for all.
     */
    suspend fun askable(series: List<TrackFinder.InLibrary>): Set<Long> {
        val sites = db.query(NAMED) { getLong(0)!! to getString(1)?.let(MangaTracker::fromKey) }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, named) -> named.filterNotNull().toSet() }
        val asked = db.query("SELECT manga_id FROM ${NeiroTables.SourceAsked.name}") { getLong(0)!! }.toHashSet()
        val isHere = HashMap<Long, Boolean>()
        return series.filter { one ->
            val manga = one.manga
            val named = sites[manga.source]
            manga.trackers.isEmpty() && manga.id !in asked &&
                (if (named == null) !one.isLinked else one.isLedToBy(named)) &&
                isHere.getOrPut(manga.source) { sourceManager.get(manga.source) != null }
        }.mapTo(HashSet()) { it.manga.id }
    }

    /** Whether ids on the sites [named] lead to a tracker it can be put on, by themselves or as MangaBaka is asked by them. */
    private fun TrackFinder.InLibrary.isLedToBy(named: Set<MangaTracker>): Boolean {
        val isAsked = said.matchesWithMangaBaka() && named.any { it in CatalogSite.ASKED_BY }
        return open.keys.any { it in named || (isAsked && it in CatalogSite.TRACKERS) }
    }

    /** Whether [source] named an id for any series. */
    suspend fun isKnown(source: Long): Boolean = sourceAsked.isKnown(source)

    /** What came of [ask]: [REFUSED] is a source that wants to be left alone. */
    enum class Answer {
        ANSWERED,
        FAILED,
        REFUSED,
        NOT_ASKED,
        ;

        val hasFailed: Boolean get() = this == FAILED || this == REFUSED
    }

    /** Has the details of the series [id] fetched, unless they were meanwhile or it isn't to be tracked any more. */
    suspend fun ask(id: Long): Answer = try {
        val manga = getManga.await(id)
        if (manga == null || manga.trackers.isNotEmpty() || sourceAsked.isAsked(id) || finder.open(manga).isEmpty()) {
            Answer.NOT_ASKED
        } else {
            val fetched = updateFromRemote(manga, updateDetails = true)
            // Its details may be here though its chapters failed
            if (getManga.await(id)?.trackers.isNullOrEmpty()) {
                val _ = fetched.getOrThrow()
            }
            Answer.ANSWERED
        }
    } catch (e: Throwable) {
        // A cancelled one comes back as a failure, and extensions throw errors too
        currentCoroutineContext().ensureActive()
        logcat(LogPriority.WARN, e) { "Scan: no answer from the source" }
        if (e is HttpException && e.code == TOO_MANY_REQUESTS) Answer.REFUSED else Answer.FAILED
    }

    private companion object {
        const val TOO_MANY_REQUESTS = 429

        /** The sites each source named an id on, for any series. */
        const val NAMED = """
            SELECT DISTINCT m.source_id, j.key FROM manga m JOIN json_each(m.remote_trackers) j
            WHERE m.remote_trackers != '{}'
        """
    }
}
