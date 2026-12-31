package neiro.flows

import neiro.story.SeriesOpening
import org.junit.Assert.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

/**
 * A cover flies to its series' page and back, and is in its list again each time: after a change of mind on the way, out
 * of another list, and with the phone turned meanwhile.
 */
class CoverStaysFlow : Flow() {
    override val comics = (1..3L).map { Comic("Series $it", 100 + it, 200 + it, readAgo = 1.days, cover = 300) }
    override val isAnimated = true

    override fun fill(home: Home) {
        home.isSetUp()
        home.library(comics)
        home.set("pref_neiro_library_cover_to_page", true)
    }

    override val parts = listOf<Phone.() -> Unit>({
        tap("Library")
        seeCovers("at first")

        openInFlight("Series 1")
        clock.pass(2.seconds)
        back()
        seeCovers("after a page")

        openInFlight("Series 1")
        back()
        seeCovers("after a change of mind")

        tap("Home")
        tap("History")
        seeCovers("in History")
        openInFlight("Series 2")
        clock.pass(2.seconds)
        back()
        seeCovers("in History after a page")
        back()
        tap("Library")
        seeCovers("in the other list")

        openInFlight("Series 3")
        clock.pass(2.seconds)
        turn()
        back()
        seeCovers("turned with a page open")

        openInFlight("Series 3")
        turn()
        clock.pass(2.seconds)
        back()
        seeCovers("turned on the way")
    })

    private fun Phone.openInFlight(title: String) {
        tap(title)
        assertTrue("The cover of $title doesn't fly", SeriesOpening.move?.flight != null)
    }

    private fun Phone.seeCovers(at: String) {
        comics.forEach { see(it.title) }
        clock.pass(2.seconds)
        comics.forEach { comic -> assertTrue("No cover of ${comic.title} $at", hasCover(comic.title)) }
    }
}
