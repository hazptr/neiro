package neiro.tray

import androidx.compose.runtime.BroadcastFrameClock
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class TrayStateTest {

    @Test
    fun `a row at the foot goes up by what its tray turns out to be`() = runTest {
        val rows = object : TrayRows {
            override val span = 1
            override val shown = listOf(TrayRows.Item(5L, top = 800, bottom = 1000))
            override val bottom = 1000
            override val inset = 0
            override val isScrolling = false
            var top = 0
            override fun put(index: Int, offset: Int) {
                index shouldBe 5
                top = -offset
            }
        }
        val clock = BroadcastFrameClock()
        var height = 268
        val opening = launch(clock) { TrayState<Unit>().open(5, Unit, rows, (0L..5L).toList(), { height }) }
        runCurrent()
        rows.top shouldBe 800
        var now = 0L
        while (opening.isActive) {
            clock.sendFrame(now)
            runCurrent()
            now += 16_000_000
            if (now > 48_000_000) height = 300
        }
        rows.top shouldBe 500
    }

    @Test
    fun `two quick taps are a double tap, two slow ones aren't`() {
        val state = TrayState<Unit>()
        state.tap(1, 1000) shouldBe CoverTaps.Tap.Opened
        state.tap(1, 1200) shouldBe CoverTaps.Tap.Twice
        // The third starts over
        state.tap(1, 1300) shouldBe CoverTaps.Tap.Opened
        state.tap(1, 5000) shouldBe CoverTaps.Tap.Opened
    }

    @Test
    fun `quick taps on two covers open the second`() {
        val state = TrayState<Unit>()
        state.tap(1, 1000) shouldBe CoverTaps.Tap.Opened
        state.tap(2, 1100) shouldBe CoverTaps.Tap.Opened
    }

    @Test
    fun `a tap where the cover was does nothing for a moment`() {
        fun echo(after: Long, near: Boolean = true, onCover: Boolean = false, lifted: Boolean = true) =
            CoverTaps.echoOf(after, near, onCover, lifted)
        echo(200) shouldBe CoverTaps.Echo.Twice
        echo(600) shouldBe CoverTaps.Echo.Swallowed
        echo(1500) shouldBe CoverTaps.Echo.None
        echo(600, near = false) shouldBe CoverTaps.Echo.None
        // The cover takes its own taps
        echo(600, onCover = true) shouldBe CoverTaps.Echo.None
        echo(600, lifted = false) shouldBe CoverTaps.Echo.None
    }
}
