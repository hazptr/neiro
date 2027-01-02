package neiro.track

import kotlinx.serialization.Serializable
import neiro.library.SeriesKey

/**
 * The entry with [id] on a tracker, which is put on the user's list [isPrivate] when it is new there. [isChange]: the
 * series is on others. [isMatched]: MangaBaka gave the id, of an entry
 * that is the series by this [proof], null from an earlier version. [isInLibrary]: it was picked for one in the library, and
 * is dropped if that leaves it. [isKept]: a scan left it to him, whatever became of that one since. One that
 * [hasFailed] may have been refused: [said] is what the tracker said to it, and [needsLogin] that it wants the user to
 * log in. It is for the [account] he had there, if that is known. [isThoughHidden]: he picked it while the series was
 * locked or in incognito. It was picked for [series], null from an earlier version: a library id may come to be another's.
 */
@Serializable
data class Pick(
    val trackerId: Long,
    val id: String,
    val hasFailed: Boolean = false,
    val isPrivate: Boolean = false,
    val isChange: Boolean = false,
    val isMatched: Boolean = false,
    val proof: Proof? = null,
    val isInLibrary: Boolean = false,
    val said: String? = null,
    val needsLogin: Boolean = false,
    val isKept: Boolean = false,
    val account: Int? = null,
    val isThoughHidden: Boolean = false,
    val series: SeriesKey? = null,
) {
    /** This one if it is for the series there is now at its library id, [now]; null for another's, or if there is none. */
    fun of(now: SeriesKey?): Pick? = when {
        now == null -> null
        series == null -> copy(series = now)
        else -> takeIf { series == now }
    }

    /** To be tried once more. */
    fun anew() = copy(hasFailed = false, said = null, needsLogin = false)
}
