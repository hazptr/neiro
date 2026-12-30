package neiro.flows

import neiro.flows.Sites.Companion.ANILIST
import neiro.flows.Sites.Companion.MYANIMELIST
import neiro.track.AutoTracking.Pick
import neiro.track.AutoTrackingGraph
import org.junit.Assert.assertEquals
import kotlin.time.Duration.Companion.minutes

/** Killed with the series on one list and the other out of reach: the next start puts it there, and only there. */
class KilledBetweenListsFlow : Flow() {
    override val comics = listOf(Comic("Moby-Dick", anilist = 101, myanimelist = 201))

    override fun fill(home: Home) {
        home.isSetUp()
        home.isLoggedIn(tracksLibrary = false, asksMangaBaka = false)
        home.library("Moby-Dick")
    }

    override val parts = listOf<Phone.() -> Unit>({
        sites.reach(ANILIST, false)
        val tracking = (graph as AutoTrackingGraph).autoTracking
        tracking.track(mangaId = 1, listOf(Pick(Home.ANILIST, "101"), Pick(Home.MYANIMELIST, "201")))
        until("on MyAnimeList") { sites.sent.size == 2 }
        assertEquals(setOf(MYANIMELIST), sites.sent.map { it.site }.toSet())
    }, {
        until("on AniList") { sites.sent.size == 4 }
        clock.pass(10.minutes)
        assertEquals(listOf(MYANIMELIST, MYANIMELIST, ANILIST, ANILIST), sites.sent.map { it.site })
    })
}
