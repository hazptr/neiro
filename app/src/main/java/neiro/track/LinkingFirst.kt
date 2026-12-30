package neiro.track

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import eu.kanade.tachiyomi.data.track.EnhancedTracker
import eu.kanade.tachiyomi.ui.manga.track.TrackItem
import kotlinx.coroutines.launch
import mihon.core.metro.metroGraph
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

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
