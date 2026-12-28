package neiro.look.line

import io.kotest.matchers.floats.shouldBeLessThan
import io.kotest.matchers.shouldBe
import neiro.look.LookMotion
import org.junit.jupiter.api.Test
import kotlin.math.abs

class LineDrawingTest {

    @Test
    fun `a plucked line goes up first and is still in the end`() {
        plucked(0f) shouldBe 0f
        plucked(30f) shouldBeLessThan -5f
        plucked(LookMotion.RING_MS.toFloat()) shouldBe 0f
        plucked(Float.POSITIVE_INFINITY) shouldBe 0f
        val late = (300..360).maxOf { abs(plucked(it.toFloat())) }
        late shouldBeLessThan 0.2f
    }

    @Test
    fun `the things on the line are gone before others come`() {
        for (step in 0..20) {
            val part = step / 20f
            minOf(lineThings(part), lineAfter(part)) shouldBe 0f
        }
        listOf(lineThings(0f), lineBefore(0f), lineAfter(1f)) shouldBe listOf(1f, 1f, 1f)
        lineBefore(1f) shouldBe 0f
    }
}
