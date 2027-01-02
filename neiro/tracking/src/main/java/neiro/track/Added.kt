package neiro.track

import kotlinx.serialization.Serializable

/**
 * An entry as it was put on the user's list, when he had read up to [place] here. The dates are in epoch milliseconds,
 * and where it had none the moment it was put there: some sites set that by themselves. Those from before volumes were
 * sent have none.
 */
@Serializable
data class Added(
    val place: Double,
    val status: Long,
    val chapter: Long,
    val score: Double,
    val isPrivate: Boolean,
    val started: Long,
    val finished: Long,
    val volume: Long = 0,
) {
    companion object
}
