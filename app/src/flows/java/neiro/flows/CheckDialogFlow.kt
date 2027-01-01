package neiro.flows

import neiro.flows.Sites.Companion.ANIMEPLANET
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * A site has a check that wants a tap. Nothing in the background shows it. What the user does himself does, over leaving
 * the app and a window made anew; he turns it down, asks again and passes it, and what had waited goes there at once.
 */
@Config(shadows = [CheckPage::class, WorldsOfPages::class, WebViewParts::class])
class CheckDialogFlow : Flow() {
    override val comics = listOf(Comic("Emma", 101, 201), Comic("Dracula", 102, 202))

    override fun fill(home: Home) {
        home.isSetUp()
        home.isLoggedInToAnimePlanet()
        home.set("library_update_manga_restriction", emptySet<String>())
        home.library(comics, read = 5)
        comics.forEachIndexed { at, comic -> home.isOnAnimePlanet(at + 1L, at + 7L, comic) }
    }

    override val parts = listOf<Phone.() -> Unit>({
        CheckPages.install(RuntimeEnvironment.getApplication())
        sites.checked += ANIMEPLANET
        see("Library")
        update("/2", 6)
        markAsRead("/2")
        clock.pass(1.minutes)
        assertEquals("Tried by itself, and not shown", 1, CheckPages.opened.size)
        assertTrue("$this", !says(ASKS))

        openPage("Emma")
        tap("Tracking, Anime-Planet")
        tap("On hold")
        see("Cloudflare check")
        see(ASKS)
        tap("Cancel")
        seeNo(ASKS)
        see("Anime-Planet: Cloudflare check needed")
        assertEquals("Thrown away", 0, CheckPages.open.size)

        // He wants it after all
        tap("Tracking, Anime-Planet")
        tap("On hold")
        see(ASKS)
        leave(1.minutes) { assertEquals("Still wanted", 1, CheckPages.open.size) }
        see(ASKS)
        comeBack()
        see(ASKS)
        tap("Full screen")
        seeNo(ASKS)
        see("www.anime-planet.com")
        back()
        see(ASKS)
        tap("Full screen")
        seeNo(ASKS)
        comeBack()
        seeNo(ASKS)
        see("www.anime-planet.com")
        tap("Navigate up")
        see(ASKS)
        back()
        seeNo(ASKS)
        assertEquals("Back is Cancel", 0, CheckPages.open.size)
        assertTrue("Said twice\n$this", !says("Please update"))

        // The way by Settings is there too
        back()
        back()
        tap("More")
        tap("Settings")
        tap("Tracking")
        swipe(-0.4f)
        tap("Cloudflare check needed")
        see("Log out")
        see("Open")
        clock.pass(1.seconds)
        back()
        seeNo("Log out")
        assertEquals("Nothing there asks", 3, CheckPages.opened.size)
        back()
        back()

        openPage("Emma")
        tap("Tracking, Anime-Planet")
        tap("On hold")
        see(ASKS)
        sites.checked.clear()
        CheckPages.pass()
        until("Emma on hold, Dracula up to 6") {
            sites.sent.any { it.id == 8L && it.progress == 6 } && sites.asked.any { "/status/manga/7/5/" in it.path }
        }
        seeNo(ASKS)
        assertEquals("Thrown away", 0, CheckPages.open.size)
        assertEquals("One each time", 4, CheckPages.opened.size)
        clock.pass(1.minutes)
        assertEquals("Sent once", 1, sites.sent.count { it.id == 8L })
        seeNo("Anime-Planet: Cloudflare check needed")
    })

    private companion object {
        /** Its title is in the message after it too. */
        const val ASKS = "www.anime-planet.com wants to check you're human."
    }
}
