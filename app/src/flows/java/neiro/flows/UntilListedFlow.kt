package neiro.flows

import neiro.flows.Sites.Companion.ANILIST
import neiro.flows.Sites.Companion.MYANIMELIST
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Under the cover from the tap on Track until the series is on a list: Tracking, then Queued, both with Undo and
 * without a score, over leaving the page and a restart too. Undo drops what waits.
 */
class UntilListedFlow : Flow() {
    override val comics = listOf("Moby-Dick", "Carmilla", "Emma").mapIndexed { at, title ->
        Comic(title, 101L + at, 201L + at, isNamed = true)
    }

    override fun fill(home: Home) {
        home.isSetUp()
        home.isLoggedIn(tracksLibrary = false, asksMangaBaka = false)
        home.neverAsksToTrack()
        home.library(comics)
    }

    override val parts = listOf<Phone.() -> Unit>({
        // Online, but AniList takes its time and MyAnimeList can't be reached
        sites.slow[ANILIST] = 20.seconds
        sites.reach(MYANIMELIST, false)
        openPage("Moby-Dick")
        tap(TRACK)
        see("Undo")
        see(TRACKING)
        assertWaits()
        assertTrue("Queued at once\n$this", !says("Queued"))
        clock.pass(12.seconds)
        see(QUEUED)
        see("Undo")
        assertWaits()
        until("on AniList", within = 2.minutes) { says("Tracking, AniList, Reading, MyAnimeList, Queued") }
        see("Undo")
        assertTrue("A score\n$this", !says("Score"))
        sites.reach(MYANIMELIST, true)
        until("on both", within = 10.minutes) { says("Tracking, MyAnimeList, AniList, Reading") }
        see("Undo")
        back()
        openPage("Moby-Dick")
        see("Score")
        assertTrue("Undo came back\n$this", !says("Undo"))
        assertEquals(2, sites.sent.count { it.isNew })
        back()

        // Offline, taken back
        sites.slow.clear()
        connect(false)
        openPage("Carmilla")
        tap(TRACK)
        see(QUEUED)
        see("Undo")
        assertWaits()
        back()
        openPage("Carmilla")
        see(QUEUED)
        assertWaits()
        tap("Undo")
        see(TRACK)
        back()

        // Offline, left waiting
        openPage("Emma")
        tap(TRACK)
        see(QUEUED)
    }, {
        openPage("Emma")
        see(QUEUED)
        see("Undo")
        connect(true)
        until("on both") { says("Tracking, MyAnimeList, AniList, Reading") }
        back()
        openPage("Carmilla")
        see(TRACK)
        clock.pass(10.minutes)
        assertEquals(
            listOf(101L, 103L, 201L, 203L),
            sites.sent.filter { it.isNew }.map { it.id }.sorted(),
        )
    })

    /** Nothing of a score, and no way to the status, while it is on no list. */
    private fun Phone.assertWaits() = assertTrue("A score or status\n$this", !says("Score") && !says("Reading"))

    private companion object {
        const val TRACK = "Track, MyAnimeList, AniList"
        const val TRACKING = "Tracking, MyAnimeList, AniList"
        const val QUEUED = "$TRACKING, Queued"
    }
}
