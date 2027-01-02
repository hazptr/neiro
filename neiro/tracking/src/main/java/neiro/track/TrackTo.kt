package neiro.track

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

/**
 * Where those that are ready or to check go: on their trackers but those that are [off], by their ids. [isPrivate]: only
 * where entries can be private, and as such.
 */
@Immutable
@Serializable
data class TrackTo(val off: Set<Long> = emptySet(), val isPrivate: Boolean = false)
