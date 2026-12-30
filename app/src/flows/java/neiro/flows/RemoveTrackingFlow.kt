package neiro.flows

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * A series is taken off its lists and stays off, over a restart and a chapter read; its match is in the row, without
 * the popup, and Track puts it back.
 */
class RemoveTrackingFlow : Flow() {
    override val comics = listOf(Comic("Moby-Dick", 101, 201, listed = 3))

    override fun fill(home: Home) {
        home.isSetUp()
        home.isLoggedIn(tracksLibrary = true, asksMangaBaka = true)
        home.library(comics)
    }

    override val parts = listOf<Phone.() -> Unit>({
        openPage("Moby-Dick")
        see("Tracking, MyAnimeList, AniList, Reading")
        tap("More options")
        tap("Remove tracking")
        tap("Also remove from MyAnimeList, AniList")
        tap("OK")
        see("Track, 1 match")
        clock.pass(1.minutes)
        assertEquals("Not taken off: ${sites.sent}", 2, sites.sent.count { it.isGone })
        assertTrue("The popup came by itself\n$this", !says("via MangaBaka"))
        // As the reader says after a chapter
        graph.autoTracking.onRead(1)
        clock.pass(10.minutes)
        back()
        assertStaysOff()
    }, {
        clock.pass(10.minutes)
        assertStaysOff()
        tap("Track, 1 match")
        tap("Track")
        see("Tracking, MyAnimeList, AniList, Reading")
        clock.pass(1.minutes)
        assertEquals(2, sites.sent.count { it.isNew })
    })

    private fun Phone.assertStaysOff() {
        openPage("Moby-Dick")
        see("Track, 1 match")
        clock.pass(1.minutes)
        assertTrue("The popup came by itself\n$this", !says("via MangaBaka"))
        assertEquals("Put back: ${sites.sent}", 0, sites.sent.count { it.isNew })
    }
}
