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
        fun of(tracker: Tracker, e: Throwable): Refusal? = if (tracker.isLoggedIn) of(e) else LoggedOut

        /** The same for what may need no login. */
        fun of(e: Throwable): Refusal? = when {
            e is MALTokenExpired || e is AnimePlanetApi.SignedOut -> LoggedOut
            e is HttpException && e.code == UNAUTHORIZED -> LoggedOut
            e is Refused -> No(e.words)
            e is MALTitleNotApproved || (e is HttpException && e.code in Refused.FINAL) -> No(e.message)
            else -> null
        }
    }
}

internal fun Pick.refusedFor(why: Refusal) =
    copy(hasFailed = true, said = (why as? Refusal.No)?.words, needsLogin = why == Refusal.LoggedOut)
