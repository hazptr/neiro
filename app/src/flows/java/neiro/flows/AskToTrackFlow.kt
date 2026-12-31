package neiro.flows

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * Series whose source names their entries ask by themselves whether to be tracked: one is, one is skipped, one is left
 * without an answer, and none asks again. Don't ask ends it, over a restart too, until it is turned on in the settings.
 */
class AskToTrackFlow : Flow() {
    override val comics = listOf("Moby-Dick", "Carmilla", "Emma", "Dracula", "Persuasion").mapIndexed { at, title ->
        Comic(title, 101L + at, 201L + at, isNamed = true)
    }

    override fun fill(home: Home) {
        home.isSetUp()
        home.isLoggedIn(tracksLibrary = false, asksMangaBaka = false)
        home.library(comics)
    }

    override val parts = listOf<Phone.() -> Unit>({
        openPage("Moby-Dick")
        see(SKIP)
        clock.pass(1.minutes)
        assertTrue("Tracked without a tap: ${sites.sent}", sites.sent.isEmpty())
        tap("Track")
        see("Tracking, MyAnimeList, AniList, Reading")
        assertEquals(setOf(101L, 201L), sites.sent.filter { it.isNew }.map { it.id }.toSet())
        back()

        openPage("Carmilla")
        tap(SKIP)
        seeNo(SKIP)
        see(ROW)
        back()

        // Back leaves the page, which is no answer
        openPage("Emma")
        see(SKIP)
        back()
        listOf("Carmilla", "Emma").forEach {
            openPage(it)
            assertAsksNothing()
            back()
        }

        openPage("Dracula")
        see(SKIP)
        tap("More options")
        see("Track automatically")
        tap("Don't ask")
        seeNo(SKIP)
        see(ROW)
        back()
        openPage("Persuasion")
        assertAsksNothing()
    }, {
        openPage("Persuasion")
        assertAsksNothing()
        back()
        back()
        tap("More")
        tap("Settings")
        tap("Tracking")
        tap("Ask to track")
        repeat(3) { back() }
        tap("Library")
        openPage("Persuasion")
        see(SKIP)
        // The question from the login, for both trackers
        tap("More options")
        tap("Track automatically")
        see("Automatically track series on MyAnimeList, AniList?")
        tap("Yes")
        until("on the lists") { sites.sent.count { it.isNew } == 8 }
        clock.pass(10.minutes)
        assertEquals("Skipped, but there", 0, sites.sent.count { it.id == 102L || it.id == 202L })
    })

    private fun Phone.assertAsksNothing() {
        see(ROW)
        clock.pass(1.minutes)
        assertTrue("It asks\n$this", !says(SKIP))
    }

    private companion object {
        const val SKIP = "Skip"
        const val ROW = "Track, MyAnimeList, AniList"
    }
}
