package neiro.track

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.ViewConfiguration
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Test

/** What closes the popup under the cover, and what the tap that does still does. */
class TapBesideTest {
    private val limits = mockk<ViewConfiguration> {
        every { touchSlop } returns 10f
        every { longPressTimeoutMillis } returns 400L
    }
    private var isScrolling = false
    private val touches = Touches { isScrolling }

    private fun isTap(to: Offset = Offset(100f, 100f), after: Long = 80) = touches.isTap(to, 1000 + after, limits)

    @Test
    fun `beside one he opened a tap closes it and does nothing else`() {
        TapBeside.of(isOpen = true, isUnasked = false, isSeen = true) shouldBe TapBeside.CLOSES
    }

    @Test
    fun `one that came by itself or is out of sight closes too, and the tap does what it does`() {
        TapBeside.of(isOpen = true, isUnasked = true, isSeen = true) shouldBe TapBeside.CLOSES_TOO
        TapBeside.of(isOpen = true, isUnasked = false, isSeen = false) shouldBe TapBeside.CLOSES_TOO
    }

    @Test
    fun `without a popup a tap is as ever`() {
        for (isUnasked in listOf(false, true)) {
            for (isSeen in listOf(false, true)) {
                TapBeside.of(isOpen = false, isUnasked, isSeen) shouldBe TapBeside.NOTHING
            }
        }
    }

    @Test
    fun `a finger that goes up where it came down taps`() {
        touches.pressed(Offset(100f, 100f), 1000)
        isTap() shouldBe true
        isTap(Offset(106f, 108f)) shouldBe true
    }

    @Test
    fun `scrolling and swiping aren't taps, also back where they began`() {
        touches.pressed(Offset(100f, 100f), 1000)
        isTap(Offset(100f, 111f)) shouldBe false
        isTap() shouldBe false
    }

    @Test
    fun `holding isn't one`() {
        touches.pressed(Offset(100f, 100f), 1000)
        isTap(after = 399) shouldBe true
        isTap(after = 400) shouldBe false
    }

    @Test
    fun `neither is what stops the page, nor a finger on the popup itself`() {
        isScrolling = true
        touches.pressed(Offset(100f, 100f), 1000)
        isScrolling = false
        isTap() shouldBe false

        touches.pressed(Offset(100f, 100f), 1000)
        touches.pressed(null)
        isTap() shouldBe false
    }
}
