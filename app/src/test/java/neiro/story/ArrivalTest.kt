package neiro.story

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class ArrivalTest {
    @Test
    fun `a page that wasn't opened from a cover is there at once`() {
        val arrival = StoryView(foldOpen = true).arrival
        arrival.isBuilt shouldBe true
        arrival.isIn shouldBe true
        arrival.share shouldBe 1f
    }

    @Test
    fun `one opened from a cover waits to be built, and without animations is there then`() = runTest {
        val arrival = Arrival(isIn = false)
        arrival.isBuilt shouldBe false
        arrival.share shouldBe 0f
        arrival.build()
        arrival.run(isStill = true)
        arrival.isIn shouldBe true
        arrival.share shouldBe 1f
    }
}
