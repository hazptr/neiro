package neiro.track

import kotlinx.coroutines.flow.MutableStateFlow
import neiro.trackers.Tracker
import neiro.trackers.siteOf

/** A tracker by its [login], which nobody has as long as that is 0. */
internal class FakeTracker(override val id: Long, override val name: String = "$id", login: Int = 0) : Tracker {
    override val logins = MutableStateFlow(login)
    override val login: Int get() = logins.value
    override val isLoggedIn: Boolean get() = login != 0
    override val site get() = siteOf(id)
    override val canBePrivate = false
    override val account = "me"

    fun logIn(login: Int) {
        logins.value = login
    }

    override fun logOut() = logIn(0)
}
