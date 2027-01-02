package neiro.flows

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import tachiyomi.core.common.preference.Preference
import kotlin.time.Duration.Companion.seconds

/**
 * Two trackers turned his login down. The dialog to log in again shows nothing he didn't type, and isn't sent by itself. A tap
 * on a row leaves the tracker for good.
 */
class LoginRowsFlow : Flow() {
    override val comics = emptyList<Comic>()

    override fun fill(home: Home) {
        home.isSetUp()
        home.isLoggedInTo(KITSU, name = "me@example.org", password = "4711")
        home.isLoggedInTo(MANGAUPDATES, name = "815", password = "session")
        home.isLoggedIn(tracksLibrary = false, asksMangaBaka = false, to = emptyList())
        val down = mapOf(KITSU to "4711", MANGAUPDATES to "session").entries
            .joinToString(",", "{", "}") { (id, password) -> "\"$id\":${(password to "").hashCode()}" }
        home.set(Preference.appStateKey("neiro_logins_turned_down"), down)
    }

    override val parts = listOf<Phone.() -> Unit>({
        val kitsu = graph.trackerManager.kitsu
        tap("More")
        see("logged out")
        tap("Settings")
        tap("Tracking")
        see("Logged out")
        tapEnd("Kitsu")
        see("Log in to Kitsu")
        see("me@example.org")
        // Without a password it isn't sent. One that fails logs out
        tap("Login")
        clock.pass(10.seconds)
        assertTrue("$this", kitsu.isLoggedIn && says("Log in to Kitsu"))
        back()

        tapEnd("MangaUpdates")
        see("Log in to MangaUpdates")
        assertFalse("$this", says("815"))
        back()

        tap("Kitsu")
        see("Log out from Kitsu?")
        tap("Log out")
        until("logged out of Kitsu") { !kitsu.isLoggedIn }
        tap("MangaUpdates")
        see("Log out from MangaUpdates?")
        tap("Log out")
        seeNo("Logged out")
        assertFalse(graph.trackerManager.mangaUpdates.isLoggedIn)
    })

    private companion object {
        const val KITSU = 3L
        const val MANGAUPDATES = 7L
    }
}
