package neiro.home

import androidx.compose.foundation.ScrollState
import androidx.compose.ui.unit.IntRect
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class HomeWordsTest {

    private fun words(slot: IntRect?, scrolled: Int = 0) = HomeWords(ScrollState(scrolled)).also {
        it.slot = slot
    }

    private fun IntRect.place() = Triple(left, top, width)

    private val under = IntRect(0, 900, 400, 948)

    @Test
    fun `they stand in their room on Reading and scroll with it up to the top`() {
        words(under).at(0f, IntRect(0, 40, 400, 40)).place() shouldBe Triple(0, 900, 400)
        words(under, scrolled = 500).at(0f, IntRect(0, 40, 400, 40)).place() shouldBe Triple(0, 400, 400)
        words(under, scrolled = 2000).at(0f, IntRect(0, 40, 400, 40)).place() shouldBe Triple(0, 40, 400)
    }

    @Test
    fun `they rise to the top on the way to a list`() {
        words(under).at(0.5f, IntRect(0, 40, 400, 40)).place() shouldBe Triple(0, 470, 400)
        words(under).at(1f, IntRect(0, 40, 400, 40)).place() shouldBe Triple(0, 40, 400)
        words(under).at(2.4f, IntRect(0, 40, 400, 40)).place() shouldBe Triple(0, 40, 400)
    }

    @Test
    fun `without room on Reading they are at the top`() {
        words(null).at(0f, IntRect(0, 40, 400, 40)).place() shouldBe Triple(0, 40, 400)
    }

    @Test
    fun `a swipe over the pages is between the tabs they are of`() {
        // Home's three words, then two tabs
        val tabs = listOf(0, 0, 0, 1, 2)
        fun swiped(page: Int, offset: Float) = swipedTo(page, offset, tabs::getOrNull)
        swiped(3, 0f) shouldBe null
        swiped(3, 0.25f) shouldBe 1.25f
        swiped(4, -0.25f) shouldBe 1.75f
        swiped(3, -0.5f) shouldBe 0.5f
        swiped(1, 0.5f) shouldBe 0f
        swiped(0, -0.1f) shouldBe null
        swiped(4, 0.1f) shouldBe null
    }
}
