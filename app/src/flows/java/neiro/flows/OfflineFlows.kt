package neiro.flows

import neiro.flows.Sites.Companion.MANGABAKA
import neiro.flows.Sites.Companion.SHELF
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private fun shelf(vararg titles: String) = titles.mapIndexed { at, title -> Comic(title, 101L + at, 201L + at) }

private val SHELF_OF_3 = shelf("Emma", "Dracula", "Carmilla")

private fun Phone.asks(site: String) = sites.asked.count { it.host == site }

/** A connection that is gone before Android can use it, then one that stays. */
private fun Phone.comesAndGoes() {
    repeat(2) {
        connect(true, isUsable = false)
        clock.pass(2.seconds)
        connect(false)
        clock.pass(20.seconds)
    }
    connect(true)
}

/** A connection that goes while [site] is asked, and is back before the request ends without an answer. */
private fun Phone.breaksAsking(site: String) {
    sites.slow[site] = 10.seconds
    connect(true)
    clock.pass(3.seconds)
    connect(false)
    clock.pass(1.seconds)
    connect(true)
}

/** Nobody asks [site] in the next ten minutes. */
private fun Phone.assertQuiet(site: String) {
    clock.pass(1.minutes)
    val before = asks(site)
    clock.pass(10.minutes)
    assertEquals("Asked again", before, asks(site))
}

/** The row under the cover of a page opened offline looks for the series once there is a connection. */
class OfflineRowFillsFlow : Flow() {
    /** With two of one name nothing is asked by itself. */
    override val comics = SHELF_OF_3 + Comic("Emma", 111, 211)

    override fun fill(home: Home) {
        home.isSetUp()
        home.isLoggedIn(tracksLibrary = false, asksMangaBaka = true)
        home.library(SHELF_OF_3)
    }

    override val parts = listOf<Phone.() -> Unit>({
        connect(false)
        openPage("Emma")
        see("Track")
        assertQuiet(MANGABAKA)
        connect(true)
        see("Track, 2 matches")
        assertQuiet(MANGABAKA)
        assertEquals(1, asks(MANGABAKA))
        back()

        // Down, which no connection changes
        sites.reach(MANGABAKA, false)
        openPage("Carmilla")
        see("Track")
        assertQuiet(MANGABAKA)
    }, {
        connect(false)
        openPage("Carmilla")
        see("Track")
        clock.pass(1.minutes)
        comesAndGoes()
        // One of its name asks by itself
        see("via MangaBaka")
        assertEquals(1, asks(MANGABAKA))
    }, {
        connect(false)
        openPage("Dracula")
        see("Track")
        clock.pass(1.minutes)
        breaksAsking(MANGABAKA)
        see("via MangaBaka")
        assertEquals(2, asks(MANGABAKA))
    })
}

/** The list of matches says that nothing can be reached, and searches once there is a connection. */
class OfflineMatchListFlow : Flow() {
    override val comics = shelf("Emma", "Dracula", "Carmilla", "Frankenstein")

    override fun fill(home: Home) {
        home.isSetUp()
        home.isLoggedIn(tracksLibrary = false, asksMangaBaka = true)
        home.library(comics)
    }

    override val parts = listOf<Phone.() -> Unit>({
        openOffline("Emma")
        assertQuiet(MANGABAKA)
        assertEquals(0, asks(MANGABAKA))
        connect(true)
        see("None of these")
        assertQuiet(MANGABAKA)
        assertEquals(1, asks(MANGABAKA))
        repeat(2) { back() }

        openOffline("Carmilla")
        comesAndGoes()
        see("None of these")
        assertQuiet(MANGABAKA)
        assertEquals(2, asks(MANGABAKA))
        repeat(2) { back() }

        openOffline("Dracula")
        breaksAsking(MANGABAKA)
        see("None of these")
        assertQuiet(MANGABAKA)
        assertEquals(4, asks(MANGABAKA))
        repeat(2) { back() }
        sites.slow.clear()

        // Down, with a connection
        sites.reach(MANGABAKA, false)
        openPage("Frankenstein")
        tap("Track")
        see(UNREACHED)
        assertQuiet(MANGABAKA)
        see("Retry")
        sites.reach(MANGABAKA, true)
        assertQuiet(MANGABAKA)
        tap("Retry")
        see("None of these")
    })

    private fun Phone.openOffline(title: String) {
        connect(false)
        openPage(title)
        tap("Track")
        see(UNREACHED)
        see("Retry")
    }

    private companion object {
        const val UNREACHED = "Couldn't reach MangaBaka"
    }
}

/** The page in a tray says Offline, and comes once there is a connection. */
class OfflineTrayFlow : Flow() {
    override val comics = shelf("Emma", "Dracula", "Carmilla", "Persuasion")

    override fun fill(home: Home) {
        home.isSetUp()
        home.library(comics)
    }

    override val parts = listOf<Phone.() -> Unit>({
        openOffline("Dracula")
        assertQuiet(SHELF)
        val before = asks(SHELF)
        connect(true)
        comes()
        assertEquals(before + 1, asks(SHELF))

        openOffline("Carmilla")
        clock.pass(1.minutes)
        val again = asks(SHELF)
        comesAndGoes()
        comes()
        assertEquals(again + 1, asks(SHELF))
        tap("Carmilla")

        openOffline("Persuasion")
        clock.pass(1.minutes)
        breaksAsking(SHELF)
        comes()
        tap("Persuasion")
        sites.slow.clear()

        // Down, with a connection
        sites.reach(SHELF, false)
        tap("Emma")
        see("Didn't load")
        assertQuiet(SHELF)
        see("Retry")
        sites.reach(SHELF, true)
        assertQuiet(SHELF)
        tap("Retry")
        comes()
    })

    private fun Phone.comes() {
        seeNo("Offline")
        seeNo("Retry")
        assertQuiet(SHELF)
        assertTrue("No page\n$this", !says("Retry") && sites.asked.last { it.host == SHELF }.code == 200)
    }
}

/** What says Offline out of sight, on another tab or with the app left, asks nothing until it is seen. */
class OfflineHiddenTabFlow : Flow() {
    override val comics = SHELF_OF_3

    override fun fill(home: Home) {
        home.isSetUp()
        home.library(comics)
    }

    override val parts = listOf<Phone.() -> Unit>({
        openOffline("Carmilla")
        tap("Browse")
        clock.pass(1.minutes)
        comesUnseen { tap("Library") }

        openOffline("Dracula")
        clock.pass(1.minutes)
        leave { comesUnseen() }
        until("the page") { asks(SHELF) > 0 && !says("Offline") }
    })

    /** The connection is back and nobody asks, until [look]. */
    private fun Phone.comesUnseen(look: (() -> Unit)? = null) {
        sites.asked.clear()
        connect(true)
        clock.pass(10.minutes)
        assertEquals("Asked out of sight", 0, asks(SHELF))
        if (look == null) return
        look()
        until("the page") { asks(SHELF) == 1 && !says("Offline") }
    }
}

private fun Phone.openOffline(title: String) {
    connect(false)
    if (!says(title)) tap("Library")
    tap(title)
    see("$title ›")
    see("Offline")
    see("Retry")
}

/** The banner of a page opened offline comes with the connection, but not while a finger is on the page. */
class OfflineBannerFlow : Flow() {
    private val title = "Emma"
    override val comics = listOf(Comic(title, 101, 201, banner = "https://$SHELF/banner.png"))

    override fun fill(home: Home) {
        home.isSetUp()
        home.library(comics)
    }

    override val parts = listOf<Phone.() -> Unit>({
        connect(false)
        openPage(title)
        see("Chapter 5")
        clock.pass(1.minutes)
        val before = height(title)
        drag(-0.03f) {
            val held = height(title)
            connect(true)
            clock.pass(1.minutes)
            assertEquals("Moved under the finger", held, height(title))
            assertEquals(0, banners())
        }
        until("the banner") { banners() == 1 }
        swipe(0.2f)
        clock.pass(1.minutes)
        assertTrue("Not under it: $before, ${height(title)}", height(title) > before)
    })

    private fun Phone.banners() = sites.asked.count { it.path == "/banner.png" && it.code == 200 }
}
