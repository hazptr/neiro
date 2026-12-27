package neiro.story

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class ArrivalTest {
    @Test
    fun `a page that wasn't opened from a cover is there at once`() {
        val arrival = StoryView(foldOpen = true).arrival
        arrival.isIn shouldBe true
        arrival.share shouldBe 1f
    }

    @Test
    fun `one that comes in late is there at once without animations`() = runTest {
        val arrival = Arrival(isIn = false)
        arrival.share shouldBe 0f
        arrival.run(isStill = true)
        arrival.isIn shouldBe true
        arrival.share shouldBe 1f
    }
}
