package neiro.flows

import neiro.flows.Sites.Companion.STORE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import tachiyomi.core.common.Constants
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val SHELF_OF_60 = (1..60L).map { Comic("Series $it", 100 + it, 200 + it) }

/** Tabs out of sight ask no store and no source, also one that comes back with a search in it. */
class HiddenTabsAskNothingFlow : Flow() {
    override val comics = SHELF_OF_60

    override fun fill(home: Home) {
        home.isSetUp()
        home.library(comics)
        home.store()
    }

    override val parts = listOf<Phone.() -> Unit>({
        see("Library")
        clock.pass(10.minutes)
        // The app's own look at its start, at the store and at what it has
        assertEquals(2, asksOfStore())
        assertEquals(emptyList<String>(), ShelfSource.asked)

        tap("Browse")
        clock.pass(1.minutes)
        assertEquals("Browse didn't look by itself", 3, asksOfStore())
        write("whale")
        until("a search") { "whale" in ShelfSource.asked }
        tap("Library")
        see("Series 1")
        comeBack()
        see("Series 1")
        clock.pass(10.minutes)
        assertEquals("Searched out of sight", listOf("whale"), ShelfSource.asked)
        tap("Browse")
        see("whale")
    })

    private fun Phone.asksOfStore() = sites.asked.count { it.host == STORE }
}

/** Browse is left while its stores are asked, which shows there: Home draws no frames for that. */
class HiddenTabsStandStillFlow : Flow() {
    override val comics = SHELF_OF_60.take(3)
    override val isAnimated = true

    override fun fill(home: Home) {
        home.isSetUp()
        home.library(comics)
        home.store()
    }

    override val parts = listOf<Phone.() -> Unit>({
        see("Library")
        clock.pass(10.seconds)
        sites.slow[STORE] = 1.hours
        tap("Browse")
        see("Shelf")
        val shown = turnsInAMinute()
        assertTrue("Only $shown with the line in sight", shown > 1_000)
        tap("Home")
        clock.pass(10.seconds)
        val hidden = turnsInAMinute()
        assertTrue("$hidden out of sight", hidden < 100)
    })

    private fun Phone.turnsInAMinute(): Int {
        val before = clock.turns
        clock.pass(1.minutes)
        return clock.turns - before
    }
}

/** Scroll places and a search are still there after other tabs and a series, with nothing asked twice. */
class HiddenTabsKeepPlaceFlow : Flow() {
    override val comics = SHELF_OF_60

    override fun fill(home: Home) {
        home.isSetUp()
        home.library(comics)
    }

    override val parts = listOf<Phone.() -> Unit>({
        tap("Browse")
        write("whale")
        until("a search") { "whale" in ShelfSource.asked }
        tap("Library")
        see("Series 1")
        repeat(3) { swipe(-0.4f) }
        // Back a little: the bar of the tabs comes
        swipe(0.2f)
        val place = height("Series 25")

        listOf("Home", "Browse", "Library").forEach(::go)
        assertEquals(place, height("Series 25"))
        go("Browse")
        see("whale")
        go("Library")

        // The tabs are built anew when a series was open
        tap("Series 25")
        see("Series 25 ›")
        clock.pass(1.minutes)
        val open = height("Series 25")
        tap("Series 25 ›")
        seeNo("Library")
        back()
        see("Series 25")
        clock.pass(1.minutes)
        assertEquals(open, height("Series 25"))
        go("Browse")
        see("whale")

        // By shortcuts, the window's focus comes after the tab
        go("Library")
        comeBy(Constants.SHORTCUT_SOURCES)
        see("whale")
        comeBy(Constants.SHORTCUT_LIBRARY)
        see("Series 25")
        clock.pass(1.minutes)
        assertEquals(open, height("Series 25"))
        comeBy(Constants.SHORTCUT_SOURCES)
        see("whale")
        clock.pass(1.minutes)
        assertEquals("Searched again", 1, ShelfSource.asked.count { it == "whale" })
    })
}

/** What was read from Home shows on top in History, though that was built before. */
class HistoryTodayFlow : Flow() {
    override val comics = (1..60L).map { Comic("Series $it", 100 + it, 200 + it, readAgo = 1.days) }

    override fun fill(home: Home) {
        home.isSetUp()
        home.library(comics)
    }

    override val parts = listOf<Phone.() -> Unit>({
        tap("History")
        see("Yesterday")
        tap("Reading")
        seeNo("Yesterday")
        read(chapter = 3004)
        tap("History")
        see("Yesterday")
        assertTrue("Today isn't in sight", says("Today"))
    })
}

/** The bar with what can be done with the selected ones stays while other tabs are built. */
class SelectionStaysFlow : Flow() {
    override val comics = SHELF_OF_60

    override fun fill(home: Home) {
        home.isSetUp()
        home.library(comics)
    }

    override val parts = listOf<Phone.() -> Unit>({
        openPage("Series 1")
        see("Chapter 5")
        // The other tabs are built anew from now on
        back()
        hold("Series 10")
        selects()

        comeBy(Constants.SHORTCUT_HISTORY)
        clock.pass(1.minutes)
        see("Browse")
        assertTrue("Selects here\n$this", !says("Mark as read"))
        comeBy(Constants.SHORTCUT_LIBRARY)
        selects()
        back()
        seeNo("Mark as read")
        see("Browse")
    })
}

private fun Phone.go(to: String) {
    tap(to)
    clock.pass(1.minutes)
}

private fun Phone.selects() {
    see("Mark as read")
    clock.pass(1.minutes)
    see("Mark as read")
    assertTrue("The tabs are back\n$this", !says("Browse"))
}
