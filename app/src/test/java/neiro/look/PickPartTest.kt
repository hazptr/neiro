package neiro.look

import io.kotest.matchers.floats.shouldBeBetween
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class PickPartTest {
    private val line = pickMark(drawMs = 160) { _, _ -> }
    private val cut = pickMark(drawMs = 160, isCutBack = true) { _, _ -> }

    private fun PickPart.run(millis: Float): Boolean {
        var goesOn = true
        repeat((millis / 10).toInt()) { goesOn = goOn(10f) }
        return goesOn
    }

    @Test
    fun `one under a finger is drawn and one picked with others is simply there`() {
        val touched = PickPart(false).apply { turn(isPicked = true, isTouched = true, line) }
        touched.goOn(16f) shouldBe true
        touched.drawn.shouldBeBetween(0f, 0.9f, 0f)
        val other = PickPart(false).apply { turn(isPicked = true, isTouched = false, line) }
        other.goOn(16f) shouldBe true
        other.drawn shouldBe 1f
        other.run(60f) shouldBe false
        other.seen shouldBe 1f
    }

    @Test
    fun `a line fades and never goes back the way it came`() {
        val part = PickPart(true).apply { turn(isPicked = false, isTouched = true, line) }
        part.run(60f) shouldBe true
        part.drawn shouldBe 1f
        part.seen shouldBe 0.5f
        part.run(60f) shouldBe false
        part.seen shouldBe 0f
        part.drawn shouldBe 0f
    }

    @Test
    fun `a cut goes back the way it came`() {
        val part = PickPart(true).apply { turn(isPicked = false, isTouched = true, cut) }
        part.run(30f) shouldBe true
        part.seen shouldBe 1f
        part.drawn.shouldBeBetween(0.01f, 0.99f, 0f)
        part.run(90f) shouldBe false
        part.drawn shouldBe 0f
    }

    @Test
    fun `another touch turns it round from where it is`() {
        val part = PickPart(false).apply { turn(isPicked = true, isTouched = true, cut) }
        part.run(30f) shouldBe true
        val (seen, drawn) = part.seen to part.drawn
        part.turn(isPicked = false, isTouched = true, cut)
        part.seen shouldBe seen
        part.drawn shouldBe drawn
        part.run(120f) shouldBe false
        part.drawn shouldBe 0f
    }
}
