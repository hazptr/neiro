package neiro.flows

import android.webkit.CookieManager
import neiro.flows.Sites.Companion.ANIMEPLANET
import org.junit.Assert.assertEquals
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * The page tells a place for the box that can't be. The check is passed in full screen; the site's next one is small
 * again, and goes when nobody answers it.
 */
@Config(shadows = [CheckPage::class, WorldsOfPages::class, WebViewParts::class])
class CheckAgainFlow : Flow() {
    override val comics = listOf(Comic("Emma", 101, 201))

    override fun fill(home: Home) {
        home.isSetUp()
        home.isLoggedInToAnimePlanet()
        home.library(comics, read = 5)
        home.isOnAnimePlanet(1, 7, comics.single())
    }

    override val parts = listOf<Phone.() -> Unit>({
        CheckPages.install(RuntimeEnvironment.getApplication())
        sites.checked += ANIMEPLANET
        see("Library")
        openPage("Emma")
        tap("Tracking, Anime-Planet")
        tap("On hold")
        see(ASKS)
        clock.pass(1.seconds)
        // Any script of the page can say so
        CheckPages.say(CheckPages.open.single(), "40,600,30,500")
        clock.pass(1.seconds)
        see(ASKS)

        tap("Full screen")
        seeNo(ASKS)
        sites.checked.clear()
        CheckPages.pass()
        until("passed") { CheckPages.open.isEmpty() }
        seeNo("www.anime-planet.com")

        sites.checked += ANIMEPLANET
        CookieManager.getInstance().removeAllCookies(null)
        tap("Tracking, Anime-Planet")
        tap("Dropped")
        see(ASKS)
        clock.pass(2.minutes)
        assertEquals("Waits for him", 1, CheckPages.open.size)
        CheckPages.giveUp(clock)
        seeNo(ASKS)
        assertEquals("Thrown away", 0, CheckPages.open.size)
        see("Anime-Planet: Cloudflare check needed")
    })

    private companion object {
        const val ASKS = "www.anime-planet.com wants to check you're human."
    }
}
