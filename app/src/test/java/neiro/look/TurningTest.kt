package neiro.look

import androidx.compose.ui.util.lerp
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class TurningTest {

    @Test
    fun `it is at rest until its value is another`() {
        val turning = Turning(1f, ::lerp)
        turning.turn(1f)
        turning.count shouldBe 0
        turning.now() shouldBe 1f
    }

    @Test
    fun `it starts from where it is`() {
        val turning = Turning(0f, ::lerp)
        turning.turn(1f)
        turning.now() shouldBe 0f
        turning.part.floatValue = 0.5f
        turning.now() shouldBe 0.5f
        turning.turn(0f)
        turning.count shouldBe 2
        turning.now() shouldBe 0.5f
        turning.part.floatValue = 1f
        turning.now() shouldBe 0f
    }
}
