package neiro.flows

import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import neiro.flows.Sites.Companion.ANIMEPLANET
import neiro.track.AnimePlanetLoginActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import kotlin.time.Duration.Companion.hours

/**
 * Anime-Planet has a check that only the user can pass: he stays logged in and is shown the way to it, the site is left
 * alone, and what he read meanwhile, before and after a restart, is sent once he passed it.
 */
class CloudflareCheckFlow : Flow() {
    override val comics = listOf(Comic("Emma", 101, 201), Comic("Dracula", 102, 202))

    override fun fill(home: Home) {
        home.isSetUp()
        home.isLoggedInToAnimePlanet()
        home.set("library_update_manga_restriction", emptySet<String>())
        home.library(comics, read = 5)
        comics.forEachIndexed { at, comic -> home.isOnAnimePlanet(at + 1L, at + 7L, comic) }
    }

    override val parts = listOf<Phone.() -> Unit>({
        sites.checked += ANIMEPLANET
        see("Library")
        update("/1", 6)
        markAsRead("/1")
        clock.pass(6.hours)
        assertTrue("Asked again and again\n$this", asks() in 1..4)

        openPage("Emma")
        tap("Tracking, Anime-Planet")
        tap("On hold")
        see("Anime-Planet: Cloudflare check needed")
        tap("Open")
        opensSite()
    }, {
        sites.checked += ANIMEPLANET
        see("Library")
        update("/2", 6)
        markAsRead("/2")
        clock.pass(1.hours)
        tap("More")
        assertTrue("Logged out\n$this", !says("logged out"))
        tap("Settings")
        tap("Tracking")
        swipe(-0.4f)
        tap("Cloudflare check needed")
        see("Log out")
        tap("Open")
        opensSite()

        sites.checked.clear()
        // As the site's page does it once he passed
        val _ = MainScope().launch { graph.trackerManager.animePlanet.signIn() }
        until("both sent") { sites.sent.size == 2 }
        seeNo("Cloudflare check needed")
        clock.pass(1.hours)
        assertEquals(setOf(7L to 6, 8L to 6), sites.sent.map { it.id to it.progress }.toSet())
        assertEquals(2, sites.sent.size)
    })

    private fun Phone.asks() = sites.asked.count { it.host == ANIMEPLANET }

    private fun Phone.opensSite() = until("the site's page") { opened() == AnimePlanetLoginActivity::class.java.name }
}
