package neiro.track

import kotlinx.serialization.Serializable
import kotlin.time.Instant

/** What was found on the trackers [at] a time for a series [about] whom this was known. */
@Serializable
data class Found(
    val at: Instant,
    val about: Int,
    val title: String,
    /** Who made it and since when it runs. */
    val people: List<String>,
    val cover: String,
    /** Every tracker asked, in their order in the settings. */
    val trackers: List<FoundOn>,
) {
    val hasAny: Boolean get() = trackers.any { it.isThere }
}

/** What one tracker has; [isMatched]: MangaBaka gave the id. */
@Serializable
data class FoundOn(
    val trackerId: Long,
    val state: State,
    val id: String = "",
    val listed: Listed? = null,
    val isMatched: Boolean = false,
) {

    val isThere: Boolean get() = state == State.THERE

    enum class State { THERE, NOT_FOUND, NO_ANSWER }
}

/** An entry on the user's list, in the tracker's own numbers; [score] as it writes it, null without one. */
@Serializable
data class Listed(val status: Long, val place: Double, val score: String? = null)
