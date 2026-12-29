package neiro.look

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.runtime.BroadcastFrameClock
import io.kotest.matchers.floats.shouldBeGreaterThan
import io.kotest.matchers.floats.shouldBeLessThan
import io.kotest.matchers.ints.shouldBeLessThan
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class UnfoldTest {
    private val clock = BroadcastFrameClock()
    private var now = 0L
    private var ends = 0

    /** 400 high, over the rows from the third on. */
    private class Tray(share: Float) : ListUnfolds.Part(share) {
        override fun height(list: ListUnfolds) = 400
        override fun isOver(index: Int) = index > 2
    }

    private fun TestScope.unfolds(items: List<Item> = emptyList(), foot: Int = 1000) =
        ListUnfolds { Layout(items, foot) }.apply {
            begin(CoroutineScope(backgroundScope.coroutineContext + clock), LookMotion(), leastRow = 50f)
        }

    private fun TestScope.frames(count: Int) = repeat(count) {
        runCurrent()
        clock.sendFrame(now)
        now += 16_000_000
        runCurrent()
    }

    @Test
    fun `rows that open are built a few in each frame`() = runTest {
        val built = ArrayList<Int>()
        val building = launch(clock) { buildInPieces(5) { built += it } }
        built shouldBe emptyList()
        frames(1)
        built.single() shouldBeLessThan 4
        frames(5)
        (built.last() >= 5) shouldBe true
        building.isActive shouldBe false
    }

    @Test
    fun `it opens to its place and is on its way until then`() = runTest {
        val unfolds = unfolds()
        val tray = Tray(share = 0f)
        unfolds.move(tray, isOpening = true) { ends++ }
        unfolds.up() shouldBe 400f
        frames(5)
        unfolds.isMoving shouldBe true
        unfolds.up() shouldBeLessThan 400f
        frames(30)
        unfolds.isMoving shouldBe false
        tray.share shouldBe 1f
        ends shouldBe 1
    }

    @Test
    fun `turned round it goes back from where it is`() = runTest {
        val unfolds = unfolds()
        val tray = Tray(share = 0f)
        var hasOpened = false
        unfolds.move(tray, isOpening = true) { hasOpened = true }
        frames(5)
        val half = tray.share
        unfolds.move(tray, isOpening = false) { ends++ }
        tray.share shouldBe half
        frames(2)
        tray.share shouldBeLessThan half
        tray.share shouldBeGreaterThan 0f
        frames(30)
        hasOpened shouldBe false
        ends shouldBe 1
        unfolds.isMoving shouldBe false
    }

    @Test
    fun `settled it is at its end at once, and only once`() = runTest {
        val unfolds = unfolds()
        val (one, other) = List(2) { Tray(share = 0f) }
        unfolds.move(one, isOpening = true) { ends++ }
        unfolds.move(other, isOpening = true)
        frames(3)
        unfolds.settle { it === one }
        ends shouldBe 1
        unfolds.parts.single() shouldBe other
        frames(30)
        ends shouldBe 1
    }

    @Test
    fun `the page goes up once for one that is open from the start`() {
        var scrolled = 0f
        val page = ScrollableState { delta -> delta.also { scrolled += it } }
        val tray = object : ListUnfolds.Part(share = 1f) {
            override fun height(list: ListUnfolds) = 400
            override fun isOver(index: Int) = true
            override fun over() = 150f - scrolled
        }
        val unfolds = ListUnfolds({ page }) { null }
        repeat(3) { unfolds.raise(tray) }
        scrolled shouldBe 150f
    }

    @Test
    fun `without a page there is no way to go`() {
        ListUnfolds { null }.move(Tray(share = 0f), isOpening = true) { ends++ }
        ends shouldBe 1
    }

    @Test
    fun `it knows whether the rest still fills the screen`() = runTest {
        // What isn't seen is as low as a row can be
        val unfolds = unfolds(listOf(Item(3, 700, 100), Item(4, 800, 200)))
        unfolds.reaches(top = 700, after = 3..4) shouldBe true
        unfolds.reaches(top = 600, after = 3..4) shouldBe false
        unfolds.reaches(top = 600, after = 3..5) shouldBe false
        unfolds.reaches(top = 600, after = 3..6) shouldBe true
        unfolds.reaches(top = 1000, after = 3..<3) shouldBe true
    }

    @Test
    fun `at its top the list stays however little is left`() = runTest {
        unfolds(listOf(Item(0, 0, 500))).reaches(top = 100, after = 1..1) shouldBe true
        unfolds(listOf(Item(0, -20, 500))).reaches(top = 100, after = 1..1) shouldBe false
    }

    @Test
    fun `one that goes at once is at its end`() = runTest {
        val unfolds = unfolds()
        val tray = Tray(share = 1f)
        unfolds.move(tray, isOpening = false, isAtOnce = true) { ends++ }
        tray.share shouldBe 0f
        unfolds.isMoving shouldBe false
        ends shouldBe 1
    }

    @Test
    fun `a slot over the rows moves all of them and is there until it is shut`() = runTest {
        val unfolds = unfolds()
        val slot = UnfoldSlot(isThere = false)
        slot.show(true) { part, isOpening, onEnd -> unfolds.move(part, isOpening, onEnd = onEnd) }
        slot.isListed shouldBe true
        slot.part!!.isOver(ListUnfolds.LEAD) shouldBe true
        frames(30)
        slot.part shouldBe null
        slot.show(false) { part, isOpening, onEnd -> unfolds.move(part, isOpening, onEnd = onEnd) }
        slot.isListed shouldBe true
        frames(30)
        slot.isListed shouldBe false
    }
}
