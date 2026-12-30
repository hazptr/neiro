package neiro.flows

import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import neiro.flows.Sites.Companion.ANILIST
import neiro.flows.Sites.Companion.MYANIMELIST
import neiro.flows.Sites.Dates
import org.junit.Assert.assertEquals
import java.io.File
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes

/**
 * The first chapter read sends the day as the start date, the last one as the finish date, and one read offline its own
 * day. Dates the user has on the lists stay as they are, a year alone too, and aren't sent.
 */
class TrackerDatesFlow : Flow() {
    override val comics = listOf(
        Comic("Emma", 101, 201, chapters = 3, listed = 0),
        Comic("Carmilla", 102, 202, chapters = 3, listed = 0, started = "2019", finished = "2020-05-03"),
        Comic("Dracula", 103, 203, chapters = 3, listed = 0, started = "2019-07", finished = "2020"),
    )

    override fun fill(home: Home) {
        home.isSetUp()
        home.isLoggedIn(tracksLibrary = false, asksMangaBaka = false)
        home.set("library_update_manga_restriction", emptySet<String>())
        home.library(comics, chapters = 0, read = 0)
    }

    override val parts = listOf<Phone.() -> Unit>({
        see("Library")
        readNew(1)
        keepDay("first")
        listsHave(1, start = today, end = null)
        isOffFor = 2.days
    }, {
        see("Library")
        readNew(1, 2)
        listsHave(2, start = day("first"), end = null)
        comics.indices.forEach { update("/${it + 1}", 1, 2, 3) }
        connect(false)
        comics.indices.forEach { markAsRead("/${it + 1}") }
        clock.pass(10.minutes)
        keepDay("last")
        isOffFor = 3.days
    }, {
        see("Library")
        connect(true)
        listsHave(3, start = day("first"), end = day("last"))
        assertEquals(3, setOf(day("first"), day("last"), today).size)
    })

    /** The newest of [chapters] comes for each series, and is read. */
    private fun Phone.readNew(vararg chapters: Int) = comics.indices.forEach {
        update("/${it + 1}", *chapters)
        markAsRead("/${it + 1}")
    }

    /** Both lists are at [chapter], with these dates for the one that had none. */
    private fun Phone.listsHave(chapter: Int, start: String, end: String?) {
        until("all lists at $chapter") { sites.sent.count { it.progress == chapter } == comics.size * 2 }
        clock.pass(10.minutes)
        listOf(ANILIST to 101L, MYANIMELIST to 201L).forEach { (site, id) ->
            assertEquals(site, Dates(start, end), sites.entry(site, id)!!.dates)
        }
        sites.sent.filter { it.id % 100 != 1L }.forEach { assertEquals("$it", Dates(), it.given) }
    }

    private val today get() = "${Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date}"

    /** For the next start of the app. */
    private fun Phone.keepDay(name: String) = File(notes, name).writeText(today)
    private fun Phone.day(name: String) = File(notes, name).readText()
}
