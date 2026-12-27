package neiro.look

import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class ListFillTest {

    private val room = 1600

    /** The heights a list gets on a device that needs [nanos] for a pixel of it. */
    private fun steps(nanos: Float): List<Int> =
        generateSequence(ListFill.next(0, 0f, room)) { ListFill.next(it, nanos, room) }
            .takeWhile { it != ListFill.WHOLE }
            .toList()

    @Test
    fun `a fast device has the whole list after its first rows`() {
        steps(nanos = 1_000f) shouldBe listOf(400)
    }

    @Test
    fun `a slow one gets it in small steps that always end`() {
        for (nanos in listOf(20_000f, 200_000f, 5_000_000f, Float.MAX_VALUE)) {
            val steps = steps(nanos)
            steps.zipWithNext().forEach { (before, after) -> after shouldBeGreaterThan before }
            steps.size shouldBeLessThanOrEqual 4
        }
    }

    @Test
    fun `a list without room is done`() {
        ListFill.next(measured = 1, slowest = 0f, room = 0) shouldBe ListFill.WHOLE
    }
}
