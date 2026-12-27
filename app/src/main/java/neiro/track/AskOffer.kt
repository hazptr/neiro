package neiro.track

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.runtime.setValue
import neiro.names.SeriesName
import tachiyomi.domain.manga.model.Manga
import kotlin.time.Clock

/**
 * What was [found] for [manga] and how the user has it: which trackers are selected, all of them at first. [place] is
 * how far it is read here, null when it isn't started.
 */
@Stable
class AskOffer(val manga: Manga, val place: Double?, val found: Found, val by: AskedBy) {

    private val left = mutableStateSetOf<Long>()

    /** What is open over the tray to find another entry. */
    var search: SearchStart? by mutableStateOf(null)
        private set

    val selected: List<FoundOn> get() = found.trackers.filter(::isSelected)

    /** The series' own name when the trackers have it under another. */
    val ownName: String?
        get() = manga.title.takeIf { found.title.isNotEmpty() && SeriesName.key(it) != SeriesName.key(found.title) }

    fun isSelected(on: FoundOn): Boolean = on.isThere && on.trackerId !in left

    fun toggle(trackerId: Long) {
        if (!left.remove(trackerId)) left += trackerId
    }

    /** Looks for the entry on the tracker the user means. */
    fun search(trackerId: Long? = null) {
        search = SearchStart(
            trackerId = trackerId ?: (selected.firstOrNull() ?: found.trackers.first()).trackerId,
            by = by,
            selected = selected,
        )
    }

    fun endSearch() {
        search = null
    }

    fun track(ask: AskTracking) = ask.track(
        manga,
        picks = selected.map { AutoTracking.Pick(it.trackerId, it.id, it.listed) },
        not = left,
        by = by,
        now = Clock.System.now(),
    )

    fun skip(ask: AskTracking) = ask.skip(manga, by, Clock.System.now())
}
