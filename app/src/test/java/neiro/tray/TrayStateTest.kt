package neiro.tray

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class TrayStateTest {

    @Test
    fun `two quick taps ask for the series page, two slow ones don't`() {
        val state = TrayState()
        state.tap(1, 1000) shouldBe CoverTaps.Tap.Opened
        state.tap(1, 1200) shouldBe CoverTaps.Tap.Page
        // The third starts over
        state.tap(1, 1300) shouldBe CoverTaps.Tap.Opened
        state.tap(1, 5000) shouldBe CoverTaps.Tap.Opened
    }

    @Test
    fun `quick taps on two covers open the second`() {
        val state = TrayState()
        state.tap(1, 1000) shouldBe CoverTaps.Tap.Opened
        state.tap(2, 1100) shouldBe CoverTaps.Tap.Opened
    }

    @Test
    fun `a tap where the cover was does nothing for a moment`() {
        fun echo(after: Long, near: Boolean = true, onCover: Boolean = false, lifted: Boolean = true) =
            CoverTaps.echoOf(after, near, onCover, lifted)
        echo(200) shouldBe CoverTaps.Echo.Page
        echo(600) shouldBe CoverTaps.Echo.Swallowed
        echo(1500) shouldBe CoverTaps.Echo.None
        echo(600, near = false) shouldBe CoverTaps.Echo.None
        // The cover takes its own taps
        echo(600, onCover = true) shouldBe CoverTaps.Echo.None
        echo(600, lifted = false) shouldBe CoverTaps.Echo.None
    }
}
