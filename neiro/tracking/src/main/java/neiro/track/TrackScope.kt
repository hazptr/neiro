package neiro.track

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

/** Which series the user had looked through, to track what he picks of them. */
@Immutable
@Serializable
sealed interface TrackScope {

    /** The started ones of the library. */
    @Serializable
    data object Library : TrackScope

    /** All of the category with [id], and of those under it. */
    @Serializable
    data class Category(val id: Long) : TrackScope

    /** All he had selected, by their [ids]. */
    @Serializable
    data class Selection(val ids: List<Long>) : TrackScope
}

/**
 * What [LibraryScan.open] looks through, asked for [at] a time in epoch milliseconds, which tells it from any other. It
 * left out [hidden] series that he selected, as they are locked or incognito.
 */
@Immutable
@Serializable
data class TrackDoor(val scope: TrackScope, val at: Long, val hidden: Int = 0)

/**
 * What the page is about: the series behind [door], or the whole last scan. That covers the [scopes], began [since] then
 * and left out [hidden] series he selected.
 */
@Immutable
data class TrackView(val scopes: List<TrackScope>, val since: Long, val door: Long? = null, val hidden: Int = 0)
