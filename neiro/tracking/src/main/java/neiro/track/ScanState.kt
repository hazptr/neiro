package neiro.track

import androidx.compose.runtime.Immutable
import tachiyomi.domain.manga.model.MangaCover

/** How the scan of the library stands. */
@Immutable
sealed interface ScanState {

    /** There was none yet, or it was stopped before anything came of it. */
    data object None : ScanState

    /** [waitsFor]: it stands still for that. */
    data class Running(val done: Int, val total: Int, val waitsFor: Wait? = null) : ScanState

    /** What came of it, and still holds: so many series are [tracked], [ready] to be, or have a match [toCheck]. */
    data class Over(val tracked: Int, val ready: Int, val toCheck: Int) : ScanState

    sealed interface Wait {
        data object Connection : Wait

        /** MangaBaka or a tracker, by its [name]. */
        data class Site(val name: String) : Wait
    }
}

/** What the line over the tabs says of a scan: its [state], and the [cover] of the series it tracked last. */
@Immutable
data class ScanNews(val state: ScanState, val cover: MangaCover?)
