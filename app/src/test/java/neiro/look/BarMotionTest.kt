package neiro.look

import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.floats.shouldBeGreaterThan
import io.kotest.matchers.floats.shouldBeGreaterThanOrEqual
import io.kotest.matchers.floats.shouldBeLessThan
import io.kotest.matchers.floats.shouldBeLessThanOrEqual
import io.kotest.matchers.ints.shouldBeLessThan
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.math.roundToInt

class BarMotionTest {

    /** 380 wide: the tab shown takes 140, 60 of it its name, the others 60. */
    private val named = BarSizes(380f, 24f, FloatArray(5) { 140f }, FloatArray(5) { 60f })
    private val plain = BarSizes(400f, 24f, FloatArray(4) { 100f }, FloatArray(4))

    private fun rest(tab: Int, sizes: BarSizes = named) = BarGoal(sizes, tab.toFloat(), tab.toFloat())

    private fun swipe(at: Float) = BarGoal(named, at, at, BarPull.SWIPE)

    private fun finger(x: Float, shown: Int) = BarGoal(named, named.at(x, shown), shown.toFloat(), BarPull.FINGER)

    /** Everything that holds at any moment. */
    private fun BarSpots.check() {
        (0 until count).map(::width).sum() shouldBe (room plusOrMinus 0.05f)
        from shouldBeGreaterThanOrEqual 0f
        to shouldBeLessThanOrEqual room
        (to - from) shouldBeGreaterThanOrEqual icon - 0.01f
        for (i in 0 until count) {
            name(i) shouldBeGreaterThanOrEqual -0.01f
            // The name stays in its tab, clear of the next icon
            width(i) shouldBeGreaterThanOrEqual icon + name(i)
        }
    }

    private fun BarSpots.isAt(tab: Int) {
        from shouldBe (start(tab) plusOrMinus 0.01f)
        to shouldBe (start(tab + 1) plusOrMinus 0.01f)
    }

    /** Steps until it rests; how many. */
    private fun BarMotion.settle(to: BarGoal, each: (BarSpots) -> Unit = {}): Int {
        var steps = 1
        while (step(to, FRAME)) {
            spots.check()
            each(spots)
            steps++
            steps shouldBeLessThan 200
        }
        return steps
    }

    @Test
    fun `the tabs fill the bar and hold the mark wherever it is`() {
        for (count in 2..7) {
            val sizes = BarSizes(420f, 24f, FloatArray(count) { 120f + it * 5 }, FloatArray(count) { 40f + it * 5 })
            for (step in 0..(count - 1) * 10) sizes.place(step / 10f).check()
            for (tab in 0 until count) sizes.place(tab.toFloat()).isAt(tab)
        }
    }

    @Test
    fun `one tab has the whole bar`() {
        BarSizes(200f, 24f, floatArrayOf(200f), floatArrayOf(60f)).run {
            place(0f).isAt(0)
            at(150f, 0) shouldBe 0f
        }
    }

    @Test
    fun `halfway it is longer than a tab`() {
        plain.place(1.5f).run { to - from shouldBe (130f plusOrMinus 0.01f) }
    }

    @Test
    fun `it stretches towards the new tab and settles there`() {
        for ((from, to) in listOf(0 to 3, 3 to 0)) {
            val motion = BarMotion(rest(from, plain))
            var longest = 0f
            var first = true
            val steps = motion.settle(rest(to, plain)) {
                longest = maxOf(longest, it.to - it.from)
                if (first) {
                    val start = plain.place(from.toFloat())
                    val (ahead, behind) = abs(it.to - start.to) to abs(it.from - start.from)
                    if (to > from) ahead shouldBeGreaterThan behind else behind shouldBeGreaterThan ahead
                }
                first = false
            }
            longest shouldBeGreaterThan 130f
            motion.spots.isAt(to)
            // Under 0.6 s to the last fifth of a pixel
            steps shouldBeLessThan 36
        }
    }

    @Test
    fun `another tap on the way goes on without a jump`() {
        val motion = BarMotion(rest(0))
        var last = motion.spots.values
        for (tab in listOf(4, 1, 3, 0, 2)) {
            repeat(5) {
                motion.step(rest(tab), FRAME)
                motion.spots.check()
                motion.spots.values.indices.forEach { i -> abs(motion.spots.values[i] - last[i]) shouldBeLessThan 90f }
                last = motion.spots.values
            }
        }
        val before = motion.spots.values
        motion.step(rest(4), 0.0001f)
        motion.spots.values.indices.forEach { motion.spots.values[it] shouldBe (before[it] plusOrMinus 0.5f) }
        motion.settle(rest(4))
        motion.spots.isAt(4)
    }

    @Test
    fun `a swipe moves it with the finger`() {
        val motion = BarMotion(rest(1))
        for (at in listOf(1.01f, 1.2f, 1.5f, 1.8f, 1.99f)) {
            motion.step(swipe(at), FRAME) shouldBe true
            motion.spots.check()
            motion.spots.from shouldBe (named.place(at).from plusOrMinus 3f)
        }
        motion.settle(rest(2))
        motion.spots.isAt(2)
    }

    @Test
    fun `a finger drags it, the names stay until it is let go`() {
        val motion = BarMotion(rest(0))
        for (x in 60..350 step 10) {
            motion.step(finger(x.toFloat(), 0), FRAME) shouldBe true
            motion.spots.check()
            motion.spots.name(0) shouldBe (60f plusOrMinus 0.01f)
        }
        repeat(60) { motion.step(finger(350f, 0), FRAME) }
        motion.spots.isAt(4)
        motion.spots.held shouldBe 1f
        motion.settle(rest(4))
        motion.spots.isAt(4)
        motion.spots.name(4) shouldBe 60f
        motion.spots.held shouldBe 0f
    }

    @Test
    fun `a drag picks the tab under the finger`() {
        fun picked(x: Float, shown: Int) = named.at(x, shown).roundToInt()
        listOf(-20f, 5f, 139f, 141f, 199f, 201f, 379f, 500f).map { picked(it, 0) } shouldBe
            listOf(0, 0, 0, 1, 1, 2, 4, 4)
        listOf(59f, 61f, 199f, 201f).map { picked(it, 1) } shouldBe listOf(0, 1, 1, 2)
        (0 until 5).forEach { named.at(named.place(2f).run { start(it) + width(it) / 2 }, 2) shouldBe it.toFloat() }
    }

    @Test
    fun `with animations off it simply changes`() {
        val motion = BarMotion(rest(0))
        motion.step(rest(3), Float.POSITIVE_INFINITY) shouldBe false
        motion.spots.isAt(3)
        motion.spots.name(3) shouldBe 60f
    }

    private companion object {
        const val FRAME = 1 / 60f
    }
}
