package neiro.flows

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * Nothing is added by itself, as after Ask first in an older version: no series asks, over a restart too, and one tap
 * tracks it. Once new series are added by their source links, those he has still wait for Add.
 */
class AskToTrackFlow : Flow() {
    override val comics = listOf("Moby-Dick", "Carmilla", "Emma").mapIndexed { at, title ->
        Comic(title, 101L + at, 201L + at, isNamed = true)
    }

    override fun fill(home: Home) {
        home.isSetUp()
        home.isLoggedIn(tracksLibrary = false, asksMangaBaka = false)
        home.library(comics)
    }

    override val parts = listOf<Phone.() -> Unit>({
        openPage("Moby-Dick")
        assertAsksNothing()
        tap(ROW)
        see("Tracking, MyAnimeList, AniList, Reading")
        assertEquals(setOf(101L, 201L), sites.sent.filter { it.isNew }.map { it.id }.toSet())
    }, {
        openPage("Carmilla")
        assertAsksNothing()
        repeat(2) { back() }
        tap("More")
        tap("Settings")
        tap("Tracking")
        tap("Automatically track new series")
        tap("Source link")
        // That is for new ones
        clock.pass(10.minutes)
        assertEquals(2, sites.sent.count { it.isNew })
        tap("Add")
        until("on the lists") { sites.sent.count { it.isNew } == 6 }
        clock.pass(10.minutes)
        assertEquals(6, sites.sent.count { it.isNew })
    })

    private fun Phone.assertAsksNothing() {
        see(ROW)
        clock.pass(1.minutes)
        assertTrue("It asks\n$this", !says("Skip") && !says("Don't ask"))
    }

    private companion object {
        const val ROW = "Track, MyAnimeList, AniList"
    }
}
