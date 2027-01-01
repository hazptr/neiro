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
        // Both again when one came late: there and back ends near where it began, so there are pages left either way
        val played = (1..3).any { listOf(swipeOn(up = true), swipeOn(up = false)).all { it } }
        check(played) { "The swipes couldn't be played: three times a touch came too late. Is the phone busy?" }
    }

    /** Flings the strip, stops it with a short touch and swipes on from there. False if that came too late to tell. */
    private fun swipeOn(up: Boolean): Boolean {
        val x = device.displayWidth / 2f
        val height = device.displayHeight.toFloat()

        // How far down the screen, for a strip that goes up
        fun at(share: Float) = height * if (up) share else 1 - share
        tap("Black Dog Appears")
        val before = rest()
        check(!device.hasObject(By.clazz("androidx.recyclerview.widget.RecyclerView"))) {
            "This is the standard reader, not the high quality one"
        }
        val inTime = play(
            swipe(0, x, at(.7f), at(.35f), lasts = 80) +
                swipe(210, x, at(.65f), at(.65f), lasts = 60) +
                swipe(390, x, at(.65f), at(.43f), lasts = 80),
        )
        if (inTime) checkScrolled(before, rest(before), up)
        device.pressBack()
        return inTime
    }

    private fun checkScrolled(before: Seen, after: Seen, up: Boolean) {
        val what = "after a fling, a stop and a swipe ${if (up) "up" else "down"}"
        check(abs(after.scale - before.scale) < .05f) { "Zoomed from ${before.scale}x to ${after.scale}x $what" }
        // As far as the finger's speed takes a fling until the stop. A strip that stopped gets further only by the swipe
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
