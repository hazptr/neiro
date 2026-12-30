package neiro.look

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class TabHeightsTest {
    private val heights = mapOf(0 to 400, 1 to 800)

    @Test
    fun `it is as high as the page it is at`() {
        TabHeights.between(heights, 0f) shouldBe 400
        TabHeights.between(heights, 1f) shouldBe 800
    }

    @Test
    fun `on the way it goes with the finger`() {
        TabHeights.between(heights, 0.25f) shouldBe 500
        TabHeights.between(heights, 0.75f) shouldBe 700
    }

    @Test
    fun `a page not measured yet says nothing`() {
        TabHeights.between(heights, 1.5f) shouldBe null
        TabHeights.between(heights, 2f) shouldBe null
    }
}
