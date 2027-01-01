package neiro.device

import androidx.test.uiautomator.By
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
            takeStandardReader()
        }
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

        for (number in listOf("\\d\\d", "\\d")) {
            until("get to page $number of $chapter or the next") {
                swipe(onward, lasts = 60)
                Unit.takeIf { shows("$number / ${Site.PAGES}") }
            }
        }
        now = rest()
        check(now.page < 10 && abs(now.scale - 1) < .05f) { "Fast swipes lead from $chapter to $now" }
        repeat(3) {
            val before = now
            swipe(onward, lasts = 300)
            now = rest(before)
            check(now.down > before.down && now.page <= before.page + 1) { "After $before behind $chapter comes $now" }
        }

        val page = checkNotNull(device.findObject(By.pkg(app).depth(0)))
        fun zoom(to: Float, by: String, touch: () -> Unit) {
            touch()
            now = rest(now)
            check(abs(now.scale / to - 1) < .05f) { "$by zooms the page to ${now.scale}x, not ${to}x" }
        }
        zoom(to = 2f, by = "A double tap", ::doubleTap)
        zoom(to = 1f, by = "A double tap", ::doubleTap)
        // One pinch alone doesn't get to the limit
        zoom(to = sizes.endInclusive, by = "A pinch") { repeat(2) { page.pinchOpen(.9f, PINCH_SPEED) } }
        zoom(to = sizes.start, by = "A pinch") { repeat(2) { page.pinchClose(.9f, PINCH_SPEED) } }
        if (sizes.start < 1) zoom(to = 1f, by = "A double tap", ::doubleTap)
    }

    private fun takeStandardReader() {
        start()
        tap("More")
        tap("Settings")
        tap("Advanced")
        until("find the switch") {
            swipe(Swipe.UP, lasts = 100)
            Unit.takeIf { shows("Use high quality renderer") }
        }
        tap("Use high quality renderer")
    }

    private fun doubleTap() {
        val x = device.displayWidth / 2f
        val y = device.displayHeight / 2f
        check(play(swipe(0, x, y, y, lasts = 40) + swipe(120, x, y, y, lasts = 40))) {
            "The double tap couldn't be played: a touch came too late. Is the phone busy?"
        }
    }

    /** Over a third of the screen, in so many milliseconds. */
    private fun swipe(way: Swipe, lasts: Long) {
        val length = device.displayWidth / 3 * abs(way.x) + device.displayHeight / 3 * abs(way.y)
        fun at(share: Float, size: Int, way: Int) = size / 2 + way * length * (share - .5f)
        val touches = swipe(0, 0f, 0f, 1f, lasts).map {
            Touch(it.at, at(it.y, device.displayWidth, way.x), at(it.y, device.displayHeight, way.y), it.lifts)
        }
        // A late one is a swipe as well
        val _ = play(touches)
    }

    private companion object {
        /** In pixels a second. */
        const val PINCH_SPEED = 5000
    }

    private enum class Swipe(val x: Int, val y: Int) { UP(0, -1), LEFT(-1, 0), RIGHT(1, 0) }
}
