package neiro.flows

import neiro.flows.Sites.Companion.ANILIST
import neiro.flows.Sites.Companion.MYANIMELIST
import org.junit.Assert.assertEquals
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/**
 * Both lists have a series at chapter 8 and it is read to 3 here: its page marks the others read, with Undo, and no list
 * is told. Waved off it stays away, over a restart too.
 */
class FurtherOnListFlow : Flow() {
    override val comics = listOf(
        Comic("Moby-Dick", 101, 201, listed = 8),
        Comic("Emma", 102, 202, listed = 8),
    )

    override fun fill(home: Home) {
        home.isSetUp()
        home.isLoggedIn(tracksLibrary = true, asksMangaBaka = false)
        home.set("pref_remove_after_marked_as_read_key", true)
        home.library(comics, chapters = 10)
    }

    override val parts = listOf<Phone.() -> Unit>({
        see("Library")
        putDownload("Moby-Dick", "Chapter 4")
        // The index of them is read anew
        isOffFor = 2.hours
    }, {
        openPage("Moby-Dick")
        see("Read to 8 on MyAnimeList")
        clock.pass(1.minutes)
        val asked = askedLists()
        tap("Mark 4–8 read")
        see("Continue 9")
        seeNo("Read to 8")
        tap("Undo")
        see("Continue 4")
        clock.pass(1.minutes)
        assertEquals("Undone\n$this", 3, readOf(1))
        assertEquals(true, hasDownload("Moby-Dick", "Chapter 4"))

        tap("Mark 4–8 read")
        see("Continue 9")
        clock.pass(10.minutes)
        assertEquals(8, readOf(1))
        assertEquals("A tracker was asked\n$this", asked, askedLists())
        until("its download deleted") { !hasDownload("Moby-Dick", "Chapter 4") }
        back()

        openPage("Emma")
        see("Mark 4–8 read")
        tap("Close")
        seeNo("Read to 8")
        see("Continue 4")
        clock.pass(1.minutes)
    }, {
        openPage("Emma")
        see("Tracking, MyAnimeList, AniList, Reading")
        see("Continue 4")
        clock.pass(1.minutes)
        seeNo("Read to 8")
        assertEquals("A list was told", emptyList<Any>(), sites.sent)
    })

    private fun Phone.askedLists() = sites.asked.count { it.host in setOf(ANILIST, MYANIMELIST) }

    private fun Phone.readOf(series: Int) =
        home.rows("SELECT COUNT(*) FROM chapter WHERE manga_id = $series AND user_read = 1").single().single()!!.toInt()
}
