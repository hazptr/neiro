package neiro.track

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import logcat.LogPriority
import neiro.trackers.ANIME_PLANET
import neiro.trackers.siteOf
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.MangaTracker

/** Links a series to the entry its source names on a tracker, without a search. */
@Inject
class SourceLink(
    private val getManga: GetManga,
    private val finder: TrackFinder,
    private val identity: Identity,
    private val listEntry: ListEntry,
) {
    /** Whether [tracker] has the entry the source of the series [mangaId] names, which is then linked ([ListEntry]). */
    suspend fun link(tracker: Tracker, mangaId: Long): Boolean {
        val site = trackerOf(tracker.id) ?: return false
        val id = getManga.await(mangaId)?.let { identity.idsOf(it).named[site] } ?: return false
        return try {
            withContext(Dispatchers.IO) {
                val entry = finder.entry(tracker, id)
                val _ = entry?.let { listEntry.link(tracker, it, mangaId) }
                entry != null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Mihon's trackers throw errors too, for a status they don't know
            logcat(LogPriority.WARN, e) { "${tracker.name}: linking the entry $id failed" }
            false
        }
    }

    companion object {
        /** The tracker with Mihon's [id], when series can be looked up on it by the ids sources give. */
        fun trackerOf(id: Long): MangaTracker? = siteOf(id).takeIf { id != ANIME_PLANET }

        /** Takes the ids of [fetched] over [to] a series whose other details stay as they are. */
        fun keepIds(fetched: SManga, to: SManga) {
            if (fetched.trackers.isNotEmpty()) to.trackers = fetched.trackers
        }
    }
}

@ContributesTo(AppScope::class)
interface SourceLinkGraph {
    val sourceLink: SourceLink
}
