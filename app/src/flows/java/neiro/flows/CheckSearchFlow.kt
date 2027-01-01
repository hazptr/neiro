package neiro.flows

import android.webkit.CookieManager
import eu.kanade.tachiyomi.source.model.SManga
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * A source that a search waits for has a check. It is in its row, on another tab and with the row filtered out in the
 * message, and on the source's own page once he opens that, but not over the series he goes on to: never a dialog he
 * didn't ask for.
 */
@Config(shadows = [CheckPage::class, WorldsOfPages::class, WebViewParts::class])
class CheckSearchFlow : Flow() {
    override val comics = listOf(Comic("Emma", 101, 201))

    override fun fill(home: Home) {
        home.isSetUp()
        home.set("pinned_catalogues", setOf("${ShelfSource.ID}"))
        home.library(comics)
    }

    override val parts = listOf<Phone.() -> Unit>({
        CheckPages.install(RuntimeEnvironment.getApplication())
        ShelfSource.searchesOnSite = true
        sites.checked += Sites.SHELF
        tap("Browse")
        write("whale")
        see(IN_ROW)

        tap("Library")
        see(ASKS)
        see("Verify")
        tap("Filter")
        // Reading it gives its window the focus, as on a phone
        see("Downloaded")
        clock.pass(2.seconds)
        assertTrue("A dialog over the sheet\n$this", !says(DIALOG))
        back()
        tap("Browse")
        see(IN_ROW)
        seeNo(ASKS)

        tap("Search all 2 sources")
        see(IN_ROW)
        tap("Has results")
        see(ASKS)
        clock.pass(1.seconds)
        assertTrue("A dialog\n$this", !says(DIALOG))
        tap("Has results")
        see(IN_ROW)

        // The page waits for the row's check, which goes on there
        tap("Shelf")
        see(IN_PAGE)
        clock.pass(1.minutes)
        see(IN_PAGE)
        sites.checked.clear()
        CheckPages.pass()
        see("No results found")
        assertEquals("Thrown away", 0, CheckPages.open.size)

        // Its next page needs the check once he is at a series
        ShelfSource.found += SManga.create().apply {
            url = "/1"
            title = "Emma"
        }
        sites.checked += Sites.SHELF
        CookieManager.getInstance().removeAllCookies(null)
        sites.slow[Sites.SHELF] = 20.seconds
        writeAndGoOn("Em", into = "whale")
        tap("Emma")
        see("Chapter 5")
        val before = CheckPages.opened.size
        clock.pass(1.minutes)
        assertEquals("Needed one", before + 1, CheckPages.opened.size)
        assertTrue("Over the series\n$this", !says(CHECK) && !says(ASKS))
        sites.slow.clear()
        back()
        tap("Retry")
        see(DIALOG)
    })

    private companion object {
        const val ASKS = "${Sites.SHELF} needs a check"
        const val CHECK = "Cloudflare check"

        /** TalkBack reads the row as one. */
        const val IN_ROW = "Cloudflare check Verify"

        /** What only the page has. */
        const val IN_PAGE = "Cancel"

        /** What only the dialog has. */
        const val DIALOG = "Full screen"
    }
}
