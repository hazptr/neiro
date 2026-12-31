package neiro.flows

import neiro.flows.Sites.Companion.ANILIST
import neiro.flows.Sites.Companion.MANGABAKA
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Three with links, one only MangaBaka can look for, and one it has two of. */
private val shelf = listOf(
    Comic("Tale 1", 101, 201, isNamed = true),
    Comic("Tale 2", 102, 202, isNamed = true),
    Comic("Carmilla", 103, 203, isHalfNamed = true),
    Comic("Emma", 104, 204),
    Comic("Harbour", 105, 205),
    Comic("Harbour", 106, 206),
)

private fun Phone.openTracking() {
    tap("More")
    tap("Settings")
    tap("Tracking")
}

/** Back to the tabs, where the line is. */
private fun Phone.leaveSettings() {
    repeat(2) { back() }
    see("Home")
}

/**
 * Scan library from the settings to the end of its line, first without a connection: the line stays all the way, and says
 * what it waits for. The next start has nothing to say of it, and another scan asks MangaBaka nothing it knows.
 */
class ScanLibraryFlow : Flow() {
    override val comics = shelf

    override fun fill(home: Home) {
        home.isSetUp()
        home.isLoggedIn(tracksLibrary = true, asksMangaBaka = true)
        home.library(comics)
    }

    override val parts = listOf<Phone.() -> Unit>({
        connect(false)
        openTracking()
        see("Scan library")
        see("6 not tracked")
        tap("Scan library")
        see("Waiting for a connection · 0 of 6")
        leaveSettings()
        // The line's numbers aren't read out, and so not seen here
        see("Waiting for a connection")
        clock.pass(5.minutes)
        assertTrue("$this", says("Waiting for a connection"))

        connect(true)
        until("the end", within = 5.minutes) {
            assertTrue("$this", BAR.any(::says))
            says("Tracked 3 · 1 to check")
        }
        clock.pass(10.seconds)
        assertTrue("$this", BAR.none(::says))
        assertEquals(6, sites.sent.count { it.isNew })
    }, {
        see("Library")
        clock.pass(1.minutes)
        assertTrue("$this", BAR.none(::says))
        openTracking()
        see("3 tracked · 1 to check")
        tap("Scan library")
        see("1 to check")
        until("a new end") { !says("tracked ·") && !says("Cancel") }
        clock.pass(1.minutes)
        assertEquals("$this", 0, sites.asked.count { it.host == MANGABAKA })
        assertEquals(6, sites.sent.count { it.isNew })
    })

    private companion object {
        val BAR = listOf("Scanning", "Waiting for a connection", "Tracked 3")
    }
}

/** MangaBaka wants to be left alone, and the app is closed over it: the scan says so, goes on after a start, and ends. */
class ScanGoesOnFlow : Flow() {
    override val comics = shelf

    override fun fill(home: Home) {
        home.isSetUp()
        home.isLoggedIn(tracksLibrary = true, asksMangaBaka = true)
        home.library(comics)
    }

    override val parts = listOf<Phone.() -> Unit>({
        sites.rests(MANGABAKA, 1.hours)
        see("6 series without tracker links")
        tap("Scan")
        see("Scanning")
        see("Waiting for MangaBaka")
        openTracking()
        see("Waiting for MangaBaka · 2 of 6")
        clock.pass(10.minutes)
        assertTrue("$this", says("Waiting for MangaBaka · 2 of 6"))
        leaveSettings()
        assertEquals(4, sites.sent.count { it.isNew })
    }, {
        until("the end", within = 2.hours) { says("Tracked 3 · 1 to check") }
        assertEquals(6, sites.sent.count { it.isNew })
        assertEquals("$this", 3, sites.asked.count { it.host == MANGABAKA && it.path.endsWith("search") })
    })
}

/** A series that gets tracker links outside a scan, as by a library update, is tracked without a word over the tabs. */
class LaterFindIsSilentFlow : Flow() {
    override val comics = listOf(Comic("Carmilla", 101, 201, isHalfNamed = true))

    override fun fill(home: Home) {
        home.isSetUp()
        home.isLoggedIn(tracksLibrary = true, asksMangaBaka = true, to = listOf(Home.ANILIST))
        home.library(comics)
    }

    override val parts = listOf<Phone.() -> Unit>({
        see("Library")
        graph.autoTracking.onNewId(1)
        repeat(120) {
            clock.pass(0.5.seconds)
            assertTrue("$this", BAR.none(::says))
        }
        assertEquals(listOf(ANILIST to 101L), sites.sent.filter { it.isNew }.map { it.site to it.id })
    })

    private companion object {
        /** What it said, and what a scan says now. */
        val BAR = listOf("Searching MangaBaka", "Found 1 of 1", "Scanning", "Tracked 1")
    }
}
