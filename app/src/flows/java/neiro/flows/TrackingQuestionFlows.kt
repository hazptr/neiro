package neiro.flows

import neiro.flows.Sites.Companion.ANILIST
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/** So many series whose source names their entries; the order they were last read in isn't theirs in the library. */
private fun named(count: Int) = (1..count).map { at ->
    Comic("Tale $at", 1_000L + at, 5_000L + at, isNamed = true, readAgo = (at * 7 % count + 1).hours)
}

/** The titles of the first [most] covers, as TalkBack says them. */
private fun List<Comic>.lastRead(most: Int) = sortedBy { it.readAgo }.take(most).joinToString { it.title }

private const val TITLE = "Automatically track series on"

/** No series has tracker links: the question says so without a number, and Yes sends nothing. */
class NoSeriesQuestionFlow : Flow() {
    override val comics = emptyList<Comic>()

    override fun fill(home: Home) {
        home.isSetUp()
        home.library("Carmilla", "Emma")
    }

    override val parts = listOf<Phone.() -> Unit>({
        logIn()
        tap("Set up")
        see("Look up series on MangaBaka?")
        tap("Not now")
        see("$TITLE AniList?")
        clock.pass(1.minutes)
        see("Only series with tracker links")
        tap("Yes")
        seeNo(TITLE)
        clock.pass(10.minutes)
        assertTrue("$this", sites.sent.isEmpty() && !says("Set up"))
    })
}

/** One series: the app is closed over the question, which comes again; what Ask first says holds. */
class OneSeriesQuestionFlow : Flow() {
    override val comics = named(1)

    override fun fill(home: Home) {
        home.isSetUp()
        home.library(comics)
    }

    override val parts = listOf<Phone.() -> Unit>({
        logIn()
        tap("Set up")
        tap("Not now")
        see("1 series with tracker links now, more as you read")
        see("Tale 1")
    }, {
        graph.trackPreferences.autoUpdateTrack.set(false)
        tap("Set up")
        see("$TITLE AniList?")
        see("1 series with tracker links")
        assertTrue("$this", !says("more as you read"))
        tap("Ask first")
        seeNo(TITLE)
        clock.pass(10.minutes)
    }, {
        see("Library")
        clock.pass(10.minutes)
        assertTrue("$this", sites.sent.isEmpty() && !says("Set up"))
    })
}

/** Three series, two trackers: Yes puts each on both, once. */
class ThreeSeriesQuestionFlow : Flow() {
    override val comics = named(3)

    override fun fill(home: Home) {
        home.isSetUp()
        home.isLoggedIn(tracksLibrary = null, asksMangaBaka = false, to = listOf(Home.MYANIMELIST))
        home.library(comics)
    }

    override val parts = listOf<Phone.() -> Unit>({
        logIn()
        tap("Set up")
        see("$TITLE MyAnimeList, AniList?")
        see("3 series with tracker links now, more as you read")
        see(comics.lastRead(3))
        tap("Yes")
        until("on the lists") { sites.sent.size == 12 }
        clock.pass(10.minutes)
        assertEquals(12, sites.sent.size)
        assertEquals(6, sites.sent.filter { it.isNew }.map { it.site to it.id }.toSet().size)
        assertTrue("$this", sites.sent.all { it.progress == 3 } && !says("Set up"))
    })
}

/** A large library: the covers are those read last, and it gets on the list at the pace the site allows, also after
 * the app was killed. */
class ManySeriesQuestionFlow : Flow() {
    override val comics = named(1_500)

    override fun fill(home: Home) {
        home.isSetUp()
        home.library(comics)
    }

    override val parts = listOf<Phone.() -> Unit>({
        logIn()
        tap("Set up")
        tap("Not now")
        see("1500 series with tracker links now, more as you read")
        see(comics.lastRead(4))
        tap("Yes")
        reach(20)
    }, {
        reach(40)
        val most = sites.asked.filter { it.host == ANILIST }.windowed(26).minOf { it.last().at - it.first().at }
        assertTrue("26 requests in $most", most >= 1.minutes)
    })

    /** The first ones only: all 1,500 take 8 minutes here. */
    private fun Phone.reach(count: Int) {
        until("$count on the list", within = 1.hours) { sites.sent.count { it.isNew } >= count }
        val new = sites.sent.filter { it.isNew }.map { it.id }
        assertEquals("Put there twice", new.toSet().size, new.size)
        assertTrue(sites.sent.all { it.site == ANILIST && it.progress == 3 })
    }
}
