package neiro.device

import androidx.test.uiautomator.By
import org.junit.Test
import kotlin.math.abs

/** A thumb that goes through a long strip fast, in the high quality reader: the strip scrolls on and keeps its size. */
class Swipes : Check() {

    @Test
    fun scrollOn() {
        install(handed("new"))
        fill()
        tap("Library")
        tap("At sea")
        tap("Treasure Island")
        tap("Chapters ›")
        val width = device.displayWidth.toFloat()
        // In the middle, and near the edge
        for (x in listOf(width / 2, width / 18)) {
            swipeOn(x, up = true)
            swipeOn(x, up = false)
        }
    }

    /** Flings the strip, stops it with a short touch and swipes on from there. */
    private fun swipeOn(x: Float, up: Boolean) {
        val height = device.displayHeight.toFloat()

        // How far down the screen, for a strip that goes up
        fun at(share: Float) = height * if (up) share else 1 - share
        val touches = swipe(0, x, at(.7f), at(.35f), lasts = 80) +
            swipe(210, x, at(.65f), at(.65f), lasts = 60) +
            swipe(390, x, at(.65f), at(.43f), lasts = 80)

        val played = (1..5).any {
            tap("Black Dog Appears")
            val before = rest()
            check(!device.hasObject(By.clazz("androidx.recyclerview.widget.RecyclerView"))) {
                "This isn't the high quality reader: the phone can't run it"
            }
            play(touches).also { inTime ->
                if (inTime) checkScrolled(before, rest(before), up)
                device.pressBack()
            }
        }
        check(played) { "The swipes couldn't be played: the touches left too late, five times" }
    }

    private fun checkScrolled(before: Seen, after: Seen, up: Boolean) {
        val what = "after a fling, a stop and a swipe ${if (up) "up" else "down"}"
        check(abs(after.scale - before.scale) < .05f) { "Zoomed from ${before.scale}x to ${after.scale}x $what" }
        // The finger's speed for as long as the fling can have had: to get further takes the swipe after the stop
        val fling = .35f * device.displayHeight / device.displayWidth * Ruler.WIDTH * 260 / 80
        val way = (after.down - before.down) * if (up) 1 else -1
        check(way > fling) { "Scrolled only $way pixels $what, so one of them did nothing" }
        // The menu has the title
        seeNo("Treasure Island")
    }

    /** The strip once it stands still, after a touch somewhere else than [before]. */
    private fun rest(before: Seen? = null): Seen {
        var last: Seen? = null
        return until("see pages that stand still") {
            val now = seen()
            now.takeIf { it == last && it != before }.also { last = now }
        }
    }
}
