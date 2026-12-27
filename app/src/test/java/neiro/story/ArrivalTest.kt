package neiro.story

import io.kotest.matchers.floats.shouldBeGreaterThan
import io.kotest.matchers.floats.shouldBeLessThan
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class ArrivalTest {

    private val arrival = Arrival(isIn = false)

    @Test
    fun `the series comes first, then what is above the chapters, then rows until the screen is full, then the rest`() {
        arrival.pieces shouldBe 0
        arrival.start()
        arrival.pieces shouldBe Arrival.SERIES
        arrival.rows shouldBe 0
        arrival.next(items = 1, isFull = false)
        arrival.pieces shouldBe Arrival.ABOVE
        arrival.rows shouldBe 0
        arrival.next(items = 5, isFull = false)
        arrival.rows shouldBe 2
        arrival.next(items = 7, isFull = false)
        arrival.rows shouldBe 4
        arrival.next(items = 9, isFull = true)
        arrival.pieces shouldBe Arrival.ALL
    }

    @Test
    fun `with no more rows than fit the rest comes after the last`() {
        arrival.start()
        arrival.next(items = 1, isFull = false)
        arrival.next(items = 5, isFull = false)
        repeat(2) { arrival.next(items = 6, isFull = false) }
        arrival.pieces shouldBe Arrival.ALL
    }

    @Test
    fun `chapters the source has yet to name are waited for`() {
        arrival.isWaiting = true
        arrival.start()
        repeat(9) { arrival.next(items = 5, isFull = false) }
        arrival.pieces shouldBe Arrival.ABOVE
        arrival.isWaiting = false
        arrival.next(items = 5, isFull = false)
        arrival.rows shouldBe 2
    }

    @Test
    fun `it starts once`() {
        arrival.finish()
        arrival.start()
        arrival.pieces shouldBe Arrival.ALL
    }

    @Test
    fun `a page that wasn't opened from a cover is whole at once`() {
        val view = StoryView(foldOpen = true)
        view.arrival.pieces shouldBe Arrival.ALL
        view.arrival.isIn shouldBe true
    }

    @Test
    fun `without animations it is whole at once`() = runTest {
        arrival.start()
        arrival.run(isStill = true, { null }, { null })
        arrival.pieces shouldBe Arrival.ALL
        arrival.isIn shouldBe true
    }

    @Test
    fun `the edge goes on to every new goal and never past it`() {
        val edge = Arrival.Edge()
        edge.place(top = 100f, cover = 0f, reach = 20f, pace = 70f, least = 0.6f)
        edge.go(foot = 200f, millis = 16f) shouldBe false
        edge.at shouldBeGreaterThan 100f
        edge.at shouldBeLessThan 220f
        repeat(60) { edge.go(foot = 200f, millis = 16f) }
        edge.at shouldBe 220f
        edge.go(foot = 1000f, millis = 16f) shouldBe false
        // What it has passed stays
        edge.go(foot = 0f, millis = 16f) shouldBe true
        edge.at shouldBeGreaterThan 220f
    }
}
