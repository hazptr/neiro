package neiro.track

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.runtime.setValue
import eu.kanade.tachiyomi.data.track.model.TrackSearch
import neiro.names.SeriesName
import tachiyomi.domain.manga.model.Manga
import kotlin.time.Clock

/**
 * What was [found] for [manga] and how the user has it: which trackers are selected, all of them at first. [place] is
 * how far it is read here, null when it isn't started.
 */
@Stable
class AskOffer(val manga: Manga, val place: Double?, found: Found, val by: AskedBy) {

    var found by mutableStateOf(found)
        private set

    private val left = mutableStateSetOf<Long>()

    /** The trackers that are being asked again. */
    var asking: Set<Long> by mutableStateOf(emptySet())
        private set

    /** The tracker that is being searched. */
    var searching: Long? by mutableStateOf(null)

    val selected: List<FoundOn> get() = found.trackers.filter(::isSelected)

    /** The series' own name when the trackers have it under another. */
    val ownName: String?
        get() = manga.title.takeIf { found.title.isNotEmpty() && SeriesName.key(it) != SeriesName.key(found.title) }

    fun isSelected(on: FoundOn): Boolean = on.isThere && on.trackerId !in left && on.trackerId !in asking

    fun toggle(trackerId: Long) {
        if (!left.remove(trackerId)) left += trackerId
    }

    /** Looks for the entry on the tracker the user means. */
    fun search(trackerId: Long? = null) {
        searching = trackerId ?: (selected.firstOrNull() ?: found.trackers.first()).trackerId
    }

    /** The user picked [entry] on the tracker they were searching. */
    suspend fun pick(ask: AskTracking, entry: TrackSearch) {
        val trackerId = searching ?: return
        searching = null
        left -= trackerId
        val isOther = found.trackers.any { it.trackerId == trackerId && it.isThere }
        asking = found.trackers.filter { isOther || !it.isThere }.mapTo(HashSet()) { it.trackerId }
        try {
            found = ask.pick(manga, found, trackerId, entry)
        } finally {
            asking = emptySet()
        }
    }

    fun track(ask: AskTracking) =
        ask.track(manga, on = selected, not = found.trackers.filter { it.trackerId in left }, by, Clock.System.now())

    fun skip(ask: AskTracking) = ask.skip(manga, by, Clock.System.now())
}
