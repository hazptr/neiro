package neiro.tray

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.runtime.BroadcastFrameClock
import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.floats.shouldBeGreaterThan
import io.kotest.matchers.floats.shouldBeLessThan
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class TrayStateTest {

    /** 1000 high, showing rows one series wide. */
    private abstract class Screen(override val shown: List<TrayRows.Item>) : TrayRows {
        override val span = 1
        override val bottom = 1000
        override val inset = 0
        override val isScrolling = false
        override fun scroll(by: Float): Float = error("Not moved")
    }

    /** Laid out whole; [moved] up in all, and nothing is put anywhere. */
    private class Whole(shown: List<TrayRows.Item>) : Screen(shown) {
        var moved = 0f
        override fun put(index: Int, offset: Int) = error("Not put")
        override fun scroll(by: Float): Float = by.also { moved += it }
    }

    private fun measured() = TrayState<Unit>(TrayState.Moves(220, 220, FastOutSlowInEasing))

    /** Runs [block] with a frame every 16 ms, up to [until] of them. */
    private fun TestScope.frames(until: Int = Int.MAX_VALUE, block: suspend () -> Unit): Job {
        val clock = BroadcastFrameClock()
        val job = launch(clock) { block() }
        runCurrent()
        var frame = 0
        while (job.isActive && frame < until) {
            clock.sendFrame(frame++ * 16_000_000L)
            runCurrent()
        }
        return job
    }

    @Test
    fun `a tray has all of its room at once and the list stays`() = runTest {
        val rows = Whole(listOf(TrayRows.Item(5L, top = 100, bottom = 300)))
        val state = TrayState<Unit>()
        val ids = (0L..9L).toList()
        val opening = frames(until = 5) { state.open(5, Unit, rows, ids, { 400 }) }
        state.room shouldBe 400
        val share = state.trays.single().share
        share shouldBeGreaterThan 0f
        share shouldBeLessThan 1f
        opening.cancel()
        rows.moved shouldBe 0f
    }

    @Test
    fun `a tray goes back from where it is`() = runTest {
        val rows = Whole(listOf(TrayRows.Item(5L, top = 100, bottom = 300), TrayRows.Item("neiro_tray_0", 300, 700)))
        val state = TrayState<Unit>()
        val ids = (0L..9L).toList()
        val clock = BroadcastFrameClock()
        var now = 0L
        fun frame() {
            clock.sendFrame(now)
            now += 16_000_000
            runCurrent()
        }
        val opening = launch(clock) { state.open(5, Unit, rows, ids, { 400 }) }
        runCurrent()
        repeat(5) { frame() }
        val before = state.trays.single().share
        val closing = launch(clock) { state.close(rows, ids) }
        runCurrent()
        state.trays.single().share shouldBe before
        frame()
        state.trays.single().share shouldBeLessThan before
        while (closing.isActive || opening.isActive) frame()
        state.trays.size shouldBe 0
        state.room shouldBe 0
        state.isMoving shouldBe false
    }

    @Test
    fun `a row at the foot goes up for a tray that is there whole`() = runTest {
        val rows = Whole(listOf(TrayRows.Item(5L, top = 800, bottom = 1000)))
        val opening = frames { TrayState<Unit>().open(5, Unit, rows, (0L..9L).toList(), { 300 }) }
        opening.isCompleted shouldBe true
        rows.moved shouldBe (300f plusOrMinus 0.01f)
    }

    @Test
    fun `a list that is too short without its tray comes down with it`() = runTest {
        // 100 of the last row stay over the foot of the screen, and the tray takes 400
        val rows = Whole(
            listOf(
                TrayRows.Item(5L, top = 100, bottom = 300),
                TrayRows.Item("neiro_tray_0", 300, 700),
                TrayRows.Item(6L, 700, 1000),
                TrayRows.Item(TrayState.END, 1000, 1400),
            ),
        )
        val state = TrayState<Unit>()
        val ids = (0L..6L).toList()
        val _ = frames { state.open(5, Unit, rows, ids, { 400 }) }
        rows.moved shouldBe 0f
        val _ = frames { state.close(rows, ids) }
        rows.moved shouldBeLessThan 0f
    }

    @Test
    fun `a row at the foot goes up by what its tray turns out to be`() = runTest {
        val rows = object : Screen(listOf(TrayRows.Item(5L, top = 800, bottom = 1000))) {
            var top = 0
            override fun put(index: Int, offset: Int) {
                index shouldBe 5
                top = -offset
            }
        }
        val clock = BroadcastFrameClock()
        var height = 268
        val opening = launch(clock) { measured().open(5, Unit, rows, (0L..5L).toList(), { height }) }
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
