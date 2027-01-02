package neiro.track

import android.content.Context
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.data.track.myanimelist.MALTitleNotApproved
import eu.kanade.tachiyomi.data.track.myanimelist.MALTokenExpired
import eu.kanade.tachiyomi.network.HttpException
import mihon.core.metro.metroGraph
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

/** Has [Logins] know where [e] says that the site of [tracker] doesn't take the login, as the user reads or changes something. */
internal fun reportLogin(context: Context, tracker: Tracker, e: Throwable) {
    if (!tracker.isLoggedIn || Refusal.of(e) != Refusal.LoggedOut) return
    val logins = context.metroGraph<AutoTrackingGraph>().logins
    logins.turnedDown(tracker.id, logins.loginOf(tracker.id))
}
