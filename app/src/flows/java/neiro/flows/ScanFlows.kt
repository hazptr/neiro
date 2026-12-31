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
        // The page's numbers aren't read out
        see("Waiting for a connection")
        back()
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
        tap("Scan")
        until("a new end") { says("1 to check") && !says("Cancel") }
        clock.pass(1.minutes)
        assertEquals("$this", 0, sites.asked.count { it.host == MANGABAKA })
        assertEquals(6, sites.sent.count { it.isNew })
    })

    private companion object {
        val BAR = listOf("Scanning", "Waiting for a connection", "Tracked 3")
    }
}

/**
 * What the scan tracked, title by title as it goes: one is taken back, and one with two of its name is chosen for. Later
 * the row in the settings has it all, and another scan leaves what was taken back alone.
 */
class TrackPageFlow : Flow() {
    override val comics = shelf

    override fun fill(home: Home) {
        home.isSetUp()
        home.isLoggedIn(tracksLibrary = true, asksMangaBaka = true)
        home.library(comics)
    }

    override val parts = listOf<Phone.() -> Unit>({
        openTracking()
        tap("Scan library")
        see("Tale 1, MyAnimeList, AniList")
        until("the end", within = 5.minutes) { says("Tracked 3 · 1 to check") }
        see("Today")
        assertTrue("$this", says("Tale 2, MyAnimeList, AniList"))
        assertTrue("$this", says("Carmilla, MyAnimeList, AniList"))
        clock.pass(1.seconds)

        tapEnd("Tale 2")
        seeNo("Tale 2")
        until("off both lists") { sites.sent.count { it.isGone } == 2 }
        assertEquals(setOf(102L, 202L), sites.sent.filter { it.isGone }.map { it.id }.toSet())
        tap("Not tracked")
        see("Tale 2, Tracking removed")

        act("Harbour, Several matches", "Choose")
        see("None of these")
        tap("Harbour Manga")
        seeNo("None of these")
        tap("Tracked")
        see("Harbour, MyAnimeList, AniList")
        // The series' page, and back to the list as it was
        tap("Harbour, MyAnimeList")
        seeNo("Not tracked")
        back()
        see("Harbour, MyAnimeList, AniList")
        back()
        see("Scan library")
    }, {
        openTracking()
        tap("Scan library")
        see("Harbour, MyAnimeList, AniList")
        assertTrue("$this", !says("Cancel"))
        back()
        tap("Scan")
        until("a new end", within = 5.minutes) { says("to check") && !says("Cancel") }
        tap("Not tracked")
        see("Tale 2, Tracking removed")
        assertEquals("$this", 8, sites.sent.count { it.isNew })
    })
}

/**
 * What MangaBaka has by title is on no list until its button is tapped: one is taken out and the rest tracked, one of
 * which is taken back. Later neither is looked at again.
 */
class CheckFlow : Flow() {
    override val comics = listOf(
        Comic("Emma", 101, 201),
        Comic("Carmilla", 102, 202),
        Comic("Harbour", 103, 203),
    )

    override fun fill(home: Home) {
        home.isSetUp()
        home.isLoggedIn(tracksLibrary = true, asksMangaBaka = true)
        home.library(comics)
    }

    override val parts = listOf<Phone.() -> Unit>({
        openTracking()
        tap("Scan library")
        until("the end", within = 5.minutes) { says("3 to check") }
        tap("Check")
        see("MangaBaka")
        see("Emma, MangaBaka: Emma, Manga")
        see("Track 3")
        clock.pass(5.seconds)
        assertTrue("$this", sites.sent.isEmpty())

        tapEnd("Carmilla")
        see("Track 2")
        tap("Track 2")
        seeNo("Track 2")
        // The next lists open in its place
        see("Emma, MyAnimeList, AniList")
        see("Harbour, MyAnimeList, AniList")
        assertEquals(setOf(101L, 201L, 103L, 203L), sites.sent.filter { it.isNew }.map { it.id }.toSet())
        clock.pass(1.seconds)
        tapEnd("Harbour")
        seeNo("Harbour")
        until("off both lists") { sites.sent.count { it.isGone } == 2 }
        tap("Not tracked")
        see("Carmilla, No match")
        see("Harbour, Tracking removed")
    }, {
        openTracking()
        // What he settled in Check counts too
        see("1 tracked")
        tap("Scan")
        see("Not tracked")
        clock.pass(1.minutes)
        assertTrue("$this", !says("Cancel") && !says("Check"))
        tap("Not tracked")
        see("Carmilla, No match")
        see("Harbour, Tracking removed")
        assertEquals("$this", 4, sites.sent.count { it.isNew })
    })
}

/** With a finger on the list, what the scan tracks meanwhile is counted but moves nothing. Let go, it comes in on top. */
class HeldTrackPageFlow : Flow() {
    override val comics = (1L..12L).map { Comic("Tale $it.", 100 + it, 200 + it, isNamed = true) }

    override fun fill(home: Home) {
        home.isSetUp()
        home.isLoggedIn(tracksLibrary = true, asksMangaBaka = false)
        home.library(comics)
    }

    override val parts = listOf<Phone.() -> Unit>({
        val titles = comics.map { it.title }
        openTracking()
        tap("Scan library")
        see("Tale")
        drag(-0.1f) {
            val before = places(titles)
            assertTrue("$this", before.isNotEmpty() && says("Cancel"))
            until("the end", within = 5.minutes) { !says("Cancel") }
            assertEquals("$this", before, places(titles))
            assertTrue("$this", says("Tracked 12"))
        }
        clock.pass(3.seconds)
        val all = places(titles)
        assertTrue("$this", all.size > 5)
        see("Today")
    })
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
        see("Cancel")
        see("Waiting for MangaBaka")
        back()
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

/**
 * A series the user gave another title: its loaded details track nothing. A scan finds it by its source's title and says
 * his, and so does the page once it is tracked.
 */
class EditedTrackFlow : Flow() {
    override val comics = listOf(
        Comic(
            "Emma",
            anilist = 101,
            myanimelist = 201,
            id = 301,
            told = mapOf(MANGABAKA to Told("Jane Austen", listOf("Romance"), "Clever and rich.", cover = 100)),
        ),
    )

    override fun fill(home: Home) {
        home.isSetUp()
        home.isLoggedIn(tracksLibrary = true, asksMangaBaka = true)
        home.neverAsksToTrack()
        home.library(comics)
    }

    override val parts = listOf<Phone.() -> Unit>({
        openPage("Emma")
        tap("More options")
        tap("Edit details")
        tap("Load from MangaBaka")
        tap("Emma Manga")
        see("Author, from MangaBaka")
        write("Mine", into = "Title")
        tap("Done")
        clock.pass(5.minutes)
        assertEquals("$this", emptyList<Any>(), sites.sent)
        back()

        openTracking()
        tap("Scan library")
        until("the end", within = 5.minutes) { says("1 to check") }
        see("Mine, MangaBaka: Emma, Manga")
        clock.pass(2.seconds)
        tap("Track 1")
        see("Mine, MyAnimeList, AniList")
        assertEquals(setOf(101L, 201L), sites.sent.map { it.id }.toSet())
        assertEquals(listOf(listOf("Emma")), home.rows("SELECT remote_title FROM manga"))
    })
}

/**
 * A category from its menu, where one tracker is ticked and the other isn't: nothing is on a list until he says so. One is
 * taken out, the rest tracked, and one of those taken back. Asked for again both are there, but not ticked.
 */
class TrackCategoryFlow : Flow() {
    override val comics = shelf

    override fun fill(home: Home) {
        home.isSetUp()
        home.isLoggedIn(tracksLibrary = true, asksMangaBaka = true, to = listOf(Home.ANILIST))
        home.isLoggedIn(tracksLibrary = null, asksMangaBaka = null, to = listOf(Home.MYANIMELIST))
        home.set("pref_neiro_track_library", """{"${Home.ANILIST}":true,"${Home.MYANIMELIST}":false}""")
        home.library(comics)
        home.category(1, "Reading", 1, 2, 3)
        home.category(2, "Later", 4, 5, 6)
    }

    override val parts = listOf<Phone.() -> Unit>({
        tap("Library")
        hold("Reading")
        tap("Track")
        see("Reading")
        see("Tale 1, Reading · Ch. 3")
        see("Track 3")
        assertTrue("$this", !says("Emma") && !says("Harbour"))
        clock.pass(5.minutes)
        assertTrue("$this", sites.sent.isEmpty())

        tapEnd("Carmilla")
        tap("Track 2")
        // The one he took out keeps its list in front
        tap("Tracked")
        see("Tale 1, MyAnimeList, AniList")
        see("Tale 2, MyAnimeList, AniList")
        until("on both lists") { sites.sent.count { it.isNew } == 4 }
        assertEquals(setOf(101L, 201L, 102L, 202L), sites.sent.filter { it.isNew }.map { it.id }.toSet())
        clock.pass(1.seconds)
        tapEnd("Tale 2")
        seeNo("Tale 2")
        until("off both lists") { sites.sent.count { it.isGone } == 2 }
        tap("Not tracked")
        see("Tale 2, Tracking removed")
        tap("Ready")
        see("Carmilla")
    }, {
        tap("Library")
        hold("Reading")
        tap("Track")
        see("Track 1")
        see("Tale 2, Reading · Ch. 3")
        assertTrue("$this", !says("Tale 1") && !says("Track 2"))
        tapEnd("Tale 2")
        tap("Track 2")
        until("on both lists") { sites.sent.count { it.isNew } == 8 }
        assertTrue("$this", sites.sent.none { it.id == 104L })
    })
}

/** What he selected, one of it not started, only on AniList: the dialog takes MyAnimeList out of it. */
class TrackSelectionFlow : Flow() {
    override val comics = shelf

    override fun fill(home: Home) {
        home.isSetUp()
        home.isLoggedIn(tracksLibrary = false, asksMangaBaka = false)
        home.neverAsksToTrack()
        home.library(comics, read = 0)
    }

    override val parts = listOf<Phone.() -> Unit>({
        tap("Library")
        hold("Tale 1")
        tap("Tale 2")
        tap("Emma")
        tap("More")
        tap("Track")
        see("3 series")
        see("Tale 1, Plan to read")
        see("Track 2")
        tap("Trackers, MyAnimeList, AniList")
        tap("MyAnimeList")
        tap("OK")
        see("Trackers, AniList")
        assertTrue("$this", sites.sent.isEmpty())
        tap("Track 2")
        // Nothing is left of the list, and the next opens
        see("Tale 1, AniList")
        until("on the list") { sites.sent.count { it.isNew } == 2 }
        tap("Not tracked")
        see("Emma, No tracker links")
        tap("Tracked")
        tapEnd("Tale 1")
        seeNo("Tale 1")
        until("off the list") { sites.sent.count { it.isGone } == 1 }
        tap("Not tracked")
        see("Tale 1, Tracking removed")
        assertEquals("$this", setOf(ANILIST), sites.sent.map { it.site }.toSet())
        back()
        // Nothing is selected any more
        see("Home")
    }, {
        openTracking()
        see("1 tracked")
    })
}

/** In place of an answer he picks from his library: back from there the question is as it was, and tracking is one. */
class ChooseSeriesFlow : Flow() {
    override val comics = shelf

    override fun fill(home: Home) {
        home.isSetUp()
        home.isLoggedIn(tracksLibrary = null, asksMangaBaka = false)
        home.library(comics)
    }

    override val parts = listOf<Phone.() -> Unit>({
        tap("Set up")
        tap("Choose series")
        see("Track 3")
        back()
        see("Ask first")
        assertTrue("$this", sites.sent.isEmpty())
        tap("Choose series")
        see("Track 3")
        tapEnd("Tale 1")
        tap("Track 2")
        until("on the lists") { sites.sent.count { it.isNew } == 3 }
        back()
        seeNo("Ask first")
        see("Home")
        clock.pass(10.minutes)
        assertTrue("$this", !says("Set up") && sites.sent.none { it.id == 101L })
    })
}
