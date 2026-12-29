package neiro.track

import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.data.track.myanimelist.MALTitleNotApproved
import eu.kanade.tachiyomi.data.track.myanimelist.MALTokenExpired
import eu.kanade.tachiyomi.network.HttpException
import neiro.network.Refused

/** Why a tracker won't do something however often it is asked, unlike one that can't be reached. */
internal sealed interface Refusal {

    /** The user has to log in again. */
    data object LoggedOut : Refusal

    /** It said so, in its own [words] if it gave any. */
    data class No(val words: String?) : Refusal

    companion object {
        private const val UNAUTHORIZED = 401

        /** What [e] from [tracker] means, null when it may do it another time. */
        fun of(tracker: Tracker, e: Throwable): Refusal? = when {
            !tracker.isLoggedIn || e is MALTokenExpired || (e is HttpException && e.code == UNAUTHORIZED) -> LoggedOut
            e is Refused -> No(e.words)
            e is MALTitleNotApproved || (e is HttpException && e.code in Refused.FINAL) -> No(e.message)
            else -> null
        }
    }
}
