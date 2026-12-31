package neiro.track

import androidx.compose.runtime.Immutable
import neiro.story.StoryTrack

/** What the page of a series shows about tracking it. */
@Immutable
sealed interface TrackState {

    /** What he is asked by itself while the page is open, null for nothing. It doesn't change by his being asked. */
    val asks: TrackPopup.Question? get() = null

    /** Nothing: the user is logged in to no tracker for it, or it isn't in the library. */
    data object Nothing : TrackState

    /**
     * The row: it is on the trackers [on], or about to be, and [furthest] is what it says. [status] and [points], of
     * 10 and from the furthest with a score, are what is selected in the popups, null for none. [canUndo]: until the page is left, and as long [adding]
     * stands in the row. [isWaiting]: it is on none of them yet, so there is no status to say, and
     * [isWorking] on that.
     */
    data class Tracked(
        val on: List<StoryTrack>,
        val furthest: StoryTrack,
        val status: ListStatus?,
        val points: Int?,
        val adding: Adding? = null,
        val canUndo: Boolean = false,
        val isWaiting: Boolean = false,
        val isWorking: Boolean = false,
        override val asks: TrackPopup.Question? = null,
    ) : TrackState

    /**
     * Track, which with [isOneTap] is all it takes ([SeriesTracking.track]), as the series' ids lead to the trackers
     * [byIds], and else opens the list, or the popup with [Lookup.One]. Its source names it on those of them in [named],
     * and [lookup] is what MangaBaka has.
     */
    data class Untracked(
        val byIds: List<Long> = emptyList(),
        val named: List<Long> = emptyList(),
        val lookup: Lookup = Lookup.None,
        override val asks: TrackPopup.Question? = null,
    ) : TrackState {
        val isOneTap: Boolean get() = byIds.isNotEmpty()
    }
}

/** What MangaBaka has under the ids or the name of a series. */
@Immutable
sealed interface Lookup {

    /** Nothing to say, or no answer. */
    data object None : Lookup

    /** Nothing asked or no answer, as there was no connection ([SeriesTracking.lookAgain]). */
    data object Offline : Lookup
    data object Searching : Lookup

    /** One comic has its name: tapping Track would put it on [trackerIds]. [isOnly]: no other has, on any tracker. */
    data class One(val match: Match, val trackerIds: List<Long>, val isOnly: Boolean = true) : Lookup

    data class Several(val count: Int) : Lookup
    data object NoMatch : Lookup
}

/** MangaBaka looks for a tracked series on the other trackers by its ids, or did, and [added] some. */
@Immutable
data class Adding(val isSearching: Boolean, val added: List<Long> = emptyList())
