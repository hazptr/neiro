package neiro.flows

import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import neiro.flows.Sites.Companion.ANILIST
import neiro.flows.Sites.Companion.MYANIMELIST
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import kotlin.time.Duration.Companion.minutes

/** The popups under the cover: what closes them and what doesn't, and that a pick is sent once to each list. */
class TrackPopupsFlow : Flow() {
    override val comics = listOf(
        Comic("Moby-Dick", 101, 201, listed = 3),
        Comic("Carmilla", 102, 202),
        Comic("Emma", 103, 203),
    )

    override fun fill(home: Home) {
        home.isSetUp()
        home.isLoggedIn(tracksLibrary = false, asksMangaBaka = true)
        home.library(comics, chapters = 30)
    }

    override val parts = listOf<Phone.() -> Unit>({
        openPage("Moby-Dick")
        closes(open = "Tracking, MyAnimeList, AniList", popup = "Collapse Status")
        closes(open = "Score", popup = "Collapse Score")

        tap("Tracking, MyAnimeList, AniList")
        tap("On hold")
        seeNo("Collapse")
        see("Tracking, MyAnimeList, AniList, On hold")
        tap("Score")
        tap("8")
        see("Score 8")
        clock.pass(5.minutes)
        assertEquals(
            listOf(
                Triple(ANILIST, "PAUSED", 0),
                Triple(ANILIST, "PAUSED", 80),
                Triple(MYANIMELIST, "on_hold", 0),
                Triple(MYANIMELIST, "on_hold", 8),
            ),
            sites.sent.sortedBy { it.site != ANILIST }.map { Triple(it.site, it.status, it.score) },
        )
        assertTrue("Place lost: ${sites.sent}", sites.sent.all { it.progress == 3 })
        back()

        // It came by itself: Back leaves the page
        openPage("Carmilla")
        see("via MangaBaka")
        back()
        see("Emma")
        openPage("Carmilla")
        see("Track, 1 match")
        assertTrue("Opened by itself again\n$this", !says("via MangaBaka"))
        closes(open = "Track, 1 match", popup = "via MangaBaka", hasTitle = false)
        tap("Track, 1 match")
        tap("Track")
        see("Tracking, MyAnimeList, AniList, Reading")
        clock.pass(5.minutes)
        assertEquals(2, sites.sent.count { it.isNew })
        back()

        // It came by itself: a tap on a chapter does what it does, too
        openPage("Emma")
        see("via MangaBaka")
        tap("Chapter 5")
        until("the reader") { opened() == ReaderActivity::class.java.name }
        seeNo("via MangaBaka")
    })

    /** Back, a tap beside it, its title and holding a chapter close what [open] opens; scrolling doesn't. */
    private fun Phone.closes(open: String, popup: String, hasTitle: Boolean = true) {
        fun opens() {
            tap(open)
            see(popup)
        }
        opens()
        back()
        seeNo(popup)
        see(open)

        opens()
        tap("Chapter 5")
        seeNo(popup)
        clock.pass(1.minutes)
        assertEquals("The reader opened", null, opened())

        opens()
        swipe(-0.1f)
        clock.pass(1.minutes)
        see(popup)
        swipe(0.3f)
        see(popup)

        if (hasTitle) {
            tap("Collapse")
            seeNo(popup)
            opens()
        }
        hold("Chapter 5")
        seeNo(popup)
        see("Select all")
        back()
        seeNo("Select all")
        see(open)
    }
}
