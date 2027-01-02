package neiro.device

import androidx.test.uiautomator.By
import androidx.test.uiautomator.boundsInScreen
import org.junit.Test
import kotlin.math.abs

/** What fingers do in each of the four readers: turn pages, zoom, and read on into the next chapter. */
class Readers : Check() {

    @Test
    fun read() {
        install(handed("new"))
        fill()
        if (handed("highQuality") == "true") {
            read("At sea", "Treasure Island", "Black Dog Appears", Swipe.UP, .1f..4f)
            read("At sea", "Moby-Dick", "The Carpet-Bag", Swipe.LEFT, 1f..4f)
        }
        takeStandardReader()
        read("On land", "Life in the Woods", "Where I Lived", Swipe.UP, .5f..3f)
        read("On land", "Dracula", "A Prisoner", Swipe.RIGHT, 1f..5f)
    }

    /** Opens [chapter] and reads on in the next one, by swipes that go [onward]. [sizes] are how far fingers zoom. */
    private fun read(category: String, series: String, chapter: String, onward: Swipe, sizes: ClosedRange<Float>) {
        start()
        tap("Library")
        tap(category)
        tap(series)
        tap("Chapters ›")
        tap(chapter)
        var now = rest()
        check(now.page == 3) { "$chapter opens at page ${now.page}, not at 3" }
        // A whole page is narrower than the screen of a tablet
        val whole = now.scale
        fun checkSize(to: Float, by: String) = check(abs(now.scale / whole / to - 1) < .05f) {
            "$by zooms the page from ${whole}x to ${now.scale}x, not by $to"
        }

        val pages = if (onward == Swipe.UP) Site.STRIP_PAGES else Site.PAGES
        fun swipeTo(numbers: IntRange, lasts: Long) = until("get from $chapter to a page of $numbers by swipes") {
            swipe(onward, lasts)
            Unit.takeIf { shows("(${numbers.joinToString("|")}) / $pages") }
        }
        swipeTo(pages / 2 + 1..pages, lasts = 60)
        // Slower, as a fling could go through all of the next chapter
        swipeTo(1..pages / 2, lasts = 300)
        now = rest()
        checkSize(1f, "A fast way through")
        repeat(3) {
            val before = now
            swipe(onward, lasts = 300)
            now = rest(before)
            check(now.down > before.down && now.page <= before.page + 1) { "After $before behind $chapter comes $now" }
        }

        for (size in listOf(2f, 1f)) {
            val before = now
            doubleTap()
            now = rest(before)
            checkSize(size, "A double tap")
            check(now.page == before.page && abs(now.row - before.row) < 20) {
                "A double tap jumps from $before to $now"
            }
        }
        val unpinched = now
        val number = (1..pages).first { shows("$it / $pages") }
        val page = checkNotNull(device.findObject(By.pkg(app).depth(0)))
        fun pinch(to: Float, once: () -> Unit) {
            // Until one more changes nothing: how far one gets depends on the screen
            do {
                val before = now
                once()
                now = rest()
            } while (abs(now.scale / before.scale - 1) > .05f)
            checkSize(to, "A pinch")
        }
        pinch(sizes.endInclusive) { page.pinchOpen(.9f, PINCH_SPEED) }
        pinch(sizes.start) { page.pinchClose(.9f, PINCH_SPEED) }
        // The standard strip comes back about a page further up
        if (sizes.start == .1f) {
            doubleTap()
            now = rest(now)
            checkSize(1f, "A double tap")
            check(abs(now.down - unpinched.down) < Ruler.HEIGHT / 4) {
                "Pinches lead from $unpinched behind $chapter to $now"
            }
            see("$number / $pages")
        }

        // The one it was opened at, besides the one that was read before
        device.pressBack()
        see("2 read")
    }

    /** An emulator may have the high quality one on by itself, or not. */
    private fun takeStandardReader() {
        start()
        tap("More")
        tap("Settings")
        tap("Advanced")
        val isOn = until("find the switch") {
            swipe(Swipe.UP, lasts = 100)
            isHighQualityOn()
        }
        if (isOn) tap(HIGH_QUALITY)
        until("switch it off") { Unit.takeIf { isHighQualityOn() == false } }
    }

    // What replaces it needs Android 16
    @Suppress("DEPRECATION")
    private fun isHighQualityOn(): Boolean? {
        val title = find(HIGH_QUALITY)?.firstOrNull() ?: return null
        return front()?.shown()
            ?.find { it.isCheckable && it.boundsInScreen().contains(it.boundsInScreen().centerX(), title.centerY()) }
            ?.isChecked
    }

    private fun doubleTap() {
        val x = device.displayWidth / 2f
        val y = device.displayHeight / 2f
        check(play(swipe(0, x, y, y, lasts = 40) + swipe(120, x, y, y, lasts = 40))) {
            "The double tap couldn't be played: a touch came too late. Is the phone busy?"
        }
    }

    /** In so many milliseconds. A page needs more than half the width: after less, a slow one goes back as it should. */
    private fun swipe(way: Swipe, lasts: Long) {
        val length = device.displayWidth * 2 / 3 * abs(way.x) + device.displayHeight / 3 * abs(way.y)
        fun at(share: Float, size: Int, way: Int) = size / 2 + way * length * (share - .5f)
        val touches = swipe(0, 0f, 0f, 1f, lasts).map {
            Touch(it.at, at(it.y, device.displayWidth, way.x), at(it.y, device.displayHeight, way.y), it.lifts)
        }
        // A late one is a swipe as well
        val _ = play(touches)
    }

    private companion object {
        const val HIGH_QUALITY = "Use high quality renderer"

        /** In pixels a second. */
        const val PINCH_SPEED = 5000
    }

    private enum class Swipe(val x: Int, val y: Int) { UP(0, -1), LEFT(-1, 0), RIGHT(1, 0) }
}
