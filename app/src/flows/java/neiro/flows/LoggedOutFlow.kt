package neiro.flows

import neiro.flows.Sites.Companion.ANILIST
import org.junit.Assert.assertEquals
import kotlin.time.Duration.Companion.minutes

/** AniList doesn't take the login any more: the library goes on MyAnimeList, and on AniList once there is a new one. */
class LoggedOutFlow : Flow() {
    override val comics = (1..12L).map { Comic("Series $it", 100 + it, 200 + it, isNamed = true) }

    override fun fill(home: Home) {
        home.isSetUp()
        home.isLoggedIn(tracksLibrary = null, asksMangaBaka = false)
        home.library(comics)
    }

    override val parts = listOf<Phone.() -> Unit>({
        sites.refused += ANILIST
        openPage("Series 1")
        tap("Track, MyAnimeList, AniList")
        see("Log in to AniList")
        see("Tracking, MyAnimeList, Reading")
        back()

        graph.autoTracking.trackLibrary(listOf(Home.MYANIMELIST, Home.ANILIST), isTracked = true)
        clock.pass(10.minutes)
        assertEquals(12, sites.sent.count { it.isNew })
        tap("More")
        see("1 tracker logged out")
    }, {
        tap("More")
        see("1 tracker logged out")
        sites.refused.clear()
        logIn("another")
        seeNo("1 tracker logged out")
        until("all on AniList", within = 10.minutes) { sites.sent.count { it.isNew } == 24 }
        clock.pass(10.minutes)
        assertEquals(24, sites.sent.filter { it.isNew }.distinctBy { it.id }.size)
        assertEquals(24, sites.sent.count { it.isNew })
    })
}
