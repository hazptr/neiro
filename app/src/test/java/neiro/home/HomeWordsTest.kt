package neiro.home

import androidx.compose.foundation.ScrollState
import androidx.compose.ui.unit.IntRect
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class HomeWordsTest {

    private fun words(slot: IntRect?, foot: Int = 0, scrolled: Int = 0) = HomeWords(ScrollState(scrolled)).also {
        it.slot = slot
        it.besideFoot = foot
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
    fun `beside a picture they take the page as it scrolls away`() {
        val beside = IntRect(500, 600, 1000, 648)
        words(beside, foot = 800).at(0f, IntRect(0, 40, 1000, 40)).place() shouldBe Triple(500, 600, 500)
        words(beside, foot = 800, scrolled = 660).at(0f, IntRect(0, 40, 1000, 40)).place() shouldBe Triple(250, 40, 750)
        words(beside, foot = 800, scrolled = 900).at(0f, IntRect(0, 40, 1000, 40)).place() shouldBe Triple(0, 40, 1000)
    }
}
