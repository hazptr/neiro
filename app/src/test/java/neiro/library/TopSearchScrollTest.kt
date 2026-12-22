package neiro.library

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class TopSearchScrollTest {

    private fun scroll() = TopSearchScroll(turn = 12f)

    @Test
    fun `shown at rest and while the strip is in sight`() {
        val scroll = scroll()
        scroll.shown(searchOpen = false, stripGone = true) shouldBe true
        scroll.scrolled(-40f)
        scroll.shown(searchOpen = false, stripGone = false) shouldBe true
    }

    @Test
    fun `leaves scrolling down past the strip and comes back scrolling up`() {
        val scroll = scroll()
        scroll.scrolled(-40f)
        scroll.shown(searchOpen = false, stripGone = true) shouldBe false
        scroll.scrolled(0f)
        scroll.shown(searchOpen = false, stripGone = true) shouldBe false
        scroll.scrolled(5f)
        scroll.scrolled(8f)
        scroll.shown(searchOpen = false, stripGone = true) shouldBe true
    }

    @Test
    fun `a finger's jitter doesn't flip it`() {
        val scroll = scroll()
        scroll.scrolled(-40f)
        // Back and forth under the turn: the moves the other way start over
        scroll.scrolled(6f)
        scroll.scrolled(-3f)
        scroll.scrolled(6f)
        scroll.shown(searchOpen = false, stripGone = true) shouldBe false
        scroll.scrolled(-5f)
        scroll.scrolled(11f)
        scroll.shown(searchOpen = false, stripGone = true) shouldBe false
        scroll.scrolled(1f)
        scroll.shown(searchOpen = false, stripGone = true) shouldBe true
        scroll.scrolled(-11f)
        scroll.shown(searchOpen = false, stripGone = true) shouldBe true
    }

    @Test
    fun `stays while searching`() {
        val scroll = scroll()
        scroll.scrolled(-40f)
        scroll.shown(searchOpen = true, stripGone = true) shouldBe true
    }
}
