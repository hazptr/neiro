package neiro.flows

import neiro.flows.Sites.Companion.ANIMEPLANET
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.time.Duration.Companion.minutes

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
        assertTrue("$this", !says(TITLE))

        openPage("Emma")
        tap("Tracking, Anime-Planet")
        tap("On hold")
        see("www.anime-planet.com wants to check you're human.")
        tap("Cancel")
        seeNo(TITLE)
        see("Anime-Planet: Cloudflare check needed")
        assertEquals("Thrown away", 0, CheckPages.open.size)

        // He wants it after all
        tap("Tracking, Anime-Planet")
        tap("On hold")
        see(TITLE)
        leave(1.minutes) { assertEquals("Still wanted", 1, CheckPages.open.size) }
        see(TITLE)
        comeBack()
        see(TITLE)
        tap("Full screen")
        seeNo(TITLE)
        see("www.anime-planet.com")
        back()
        see(TITLE)
        tap("Full screen")
        seeNo(TITLE)
        comeBack()
        seeNo(TITLE)
        see("www.anime-planet.com")
        tap("Navigate up")
        see(TITLE)
        back()
        seeNo(TITLE)
        assertEquals("Back is Cancel", 0, CheckPages.open.size)

        tap("Tracking, Anime-Planet")
        tap("On hold")
        see(TITLE)
        sites.checked.clear()
        CheckPages.pass()
        until("Emma on hold, Dracula up to 6") {
            sites.sent.any { it.id == 8L && it.progress == 6 } && sites.asked.any { "/status/manga/7/5/" in it.path }
        }
        seeNo(TITLE)
        assertEquals("Thrown away", 0, CheckPages.open.size)
        assertEquals("One each time", 4, CheckPages.opened.size)
    })

    private companion object {
        const val TITLE = "Cloudflare check"
    }
}
