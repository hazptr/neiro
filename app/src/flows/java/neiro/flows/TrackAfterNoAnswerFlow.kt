package neiro.flows

import neiro.flows.Sites.Companion.ANILIST
import neiro.flows.Sites.Companion.MANGABAKA
import neiro.flows.Sites.Companion.MYANIMELIST
import neiro.flows.Sites.Sent
import org.junit.Assert.assertEquals
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** MangaBaka can't be reached, then asks for a minute's rest; the match it finds after all goes on both lists, once. */
class TrackAfterNoAnswerFlow : Flow() {
    override val comics = listOf(Comic("Moby-Dick", anilist = 101, myanimelist = 201))

    /** Each entry is put on the list, then set to what was read. */
    private val lists = listOf(true, false).flatMap { isNew ->
        listOf(
            Sent(ANILIST, 101, "CURRENT", progress = 3, isNew),
            Sent(MYANIMELIST, 201, "reading", progress = 3, isNew),
        )
    }.toSet()

    override fun fill(home: Home) {
        home.isSetUp()
        home.isLoggedIn(tracksLibrary = false, asksMangaBaka = true)
        home.library("Moby-Dick", "Carmilla", "Emma")
    }

    override val parts = listOf<Phone.() -> Unit>({
        sites.reach(MANGABAKA, false)
        openPage()
        tap("Track")
        see("Couldn't reach MangaBaka")

        sites.reach(MANGABAKA, true)
        sites.rests(MANGABAKA, 60.seconds)
        tap("Retry")
        see("Searching MangaBaka")
        see("Couldn't reach MangaBaka")
        clock.pass(60.seconds)
        tap("Retry")
        see("None of these")
        back()
        tap("Track, 1 match")
        tap("Track")
        see("AniList, Reading")
        clock.pass(5.minutes)
        assertSentOnce()
    }, {
        openPage()
        see("AniList, Reading")
        clock.pass(10.minutes)
        assertSentOnce()
    })

    private fun Phone.openPage() {
        tap("Library")
        tap("Moby-Dick")
        tap("Moby-Dick ›")
    }

    private fun Phone.assertSentOnce() {
        assertEquals(lists, sites.sent.toSet())
        assertEquals(lists.size, sites.sent.size)
    }
}
