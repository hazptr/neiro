package neiro.track

import androidx.compose.runtime.Immutable
import neiro.story.StoryTrack

/** What the page of a series shows about tracking it. */
@Immutable
sealed interface TrackState {

    /** Nothing: the user is logged in to no tracker for it, or it isn't in the library. */
    data object Nothing : TrackState

    /**
     * The row: it is on the trackers [on], or about to be, and [furthest] is what it says. [status] and [points], of
     * 10, are what is selected in the popups, null for none. [adding] stands under the row. [canUndo]: until the page
     * is left.
     */
    data class Tracked(
        val on: List<StoryTrack>,
        val furthest: StoryTrack,
        val status: ListStatus?,
        val points: Int?,
        val adding: Adding? = null,
        val canUndo: Boolean = false,
    ) : TrackState

    /**
     * Track, which with [isOneTap] is all it takes ([SeriesTracking.track]), as the series' ids lead to the trackers
     * [byIds], and else opens the list, or the popup with [Lookup.One]. Beside it stands [adding], or [lookup].
     */
    data class Untracked(
        val byIds: List<Long> = emptyList(),
        val lookup: Lookup = Lookup.None,
        val adding: Adding? = null,
    ) : TrackState {
        val isOneTap: Boolean get() = byIds.isNotEmpty()
    }
}

/** What MangaBaka has under the name of a series. */
@Immutable
sealed interface Lookup {

    /** Nothing to say. */
    data object None : Lookup
    data object Searching : Lookup

    /** One comic has its name: tapping Track would put it on [trackerIds]. The popup [opens] by itself, once. */
    data class One(val match: Match, val trackerIds: List<Long>, val opens: Boolean) : Lookup

    data class Several(val count: Int) : Lookup
    data object NoMatch : Lookup
    data object NoAnswer : Lookup
}

/**
 * MangaBaka looks for a series on other trackers by its ids, or did: of [trackerIds] it [added] some, and has it not on
 * the others ([notFound]).
 */
@Immutable
data class Adding(val isSearching: Boolean, val trackerIds: List<Long>, val added: List<Long> = emptyList()) {
    val notFound: List<Long> get() = if (isSearching) emptyList() else trackerIds - added.toSet()
}
