package neiro.track

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import eu.kanade.tachiyomi.data.track.EnhancedTracker
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.ui.manga.track.TrackItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import logcat.LogPriority
import mihon.core.metro.metroGraph
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaTracker
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/** Links a series to the entry its source names on a tracker, without a search. */
@Inject
class SourceLink(
    private val getManga: GetManga,
    private val listEntry: ListEntry,
) {
    /** Whether [tracker] has the entry the source of the series [mangaId] names, which is then linked ([ListEntry]). */
    suspend fun link(tracker: Tracker, mangaId: Long): Boolean {
        val id = getManga.await(mangaId)?.let { idOn(tracker.id, it) } ?: return false
        return try {
            withContext(Dispatchers.IO) {
                val entry = tracker.search("id:$id").firstOrNull()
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
        private val TRACKERS = mapOf(
            1L to MangaTracker.MyAnimeList,
            2L to MangaTracker.AniList,
            3L to MangaTracker.Kitsu,
            4L to MangaTracker.Shikimori,
            5L to MangaTracker.Bangumi,
            7L to MangaTracker.MangaUpdates,
            10L to MangaTracker.Hikka,
            11L to MangaTracker.MangaBaka,
            12L to MangaTracker.Comick,
        )

        /** The tracker with Mihon's [id], when series can be looked up on it by the ids sources give. */
        fun trackerOf(id: Long): MangaTracker? = TRACKERS[id]

        /** Takes the ids of [fetched] over [to] a series whose other details stay as they are. */
        fun keepIds(fetched: SManga, to: SManga) {
            if (fetched.trackers.isNotEmpty()) to.trackers = fetched.trackers
        }

        private fun idOn(trackerId: Long, manga: Manga): String? =
            manga.trackers[trackerOf(trackerId)]?.trim()?.ifEmpty { null }
    }
}

/**
 * What a tap on a tracker's row does: one not linked yet is linked to the entry the source names; where there is none,
 * and for one that is linked, [search].
 */
@Composable
fun linkingFirst(mangaId: Long, search: (TrackItem) -> Unit): (TrackItem) -> Unit {
    val scope = rememberCoroutineScope()
    val running = remember { HashSet<Long>() }
    return { item ->
        val id = item.tracker.id
        if (item.track != null || item.tracker is EnhancedTracker) {
            search(item)
        } else if (running.add(id)) {
            scope.launch {
                val isLinked = try {
                    Injekt.get<Application>().metroGraph<SourceLinkGraph>().sourceLink.link(item.tracker, mangaId)
                } finally {
                    running -= id
                }
                if (!isLinked) search(item)
            }
        }
    }
}

@ContributesTo(AppScope::class)
interface SourceLinkGraph {
    val sourceLink: SourceLink
}
