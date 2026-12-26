package neiro.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class SwipeTest {

    private fun swipe(first: Offset, then: Offset = Offset.Zero) = Swipe(Size(1000f, 100f), fling = 1500f).apply {
        start()
        move(first)
        move(then)
    }

    @Test
    fun `goes the way it began`() {
        swipe(Offset(9f, 2f), Offset(10f, 90f)).at shouldBe Offset(19f, 0f)
        swipe(Offset(2f, 9f), Offset(90f, 10f)).at shouldBe Offset(0f, 19f)
    }

    @Test
    fun `never up`() {
        swipe(Offset(0f, -50f)).run {
            at shouldBe Offset.Zero
            end(Offset(0f, -9000f)) shouldBe null
        }
    }

    @Test
    fun `leaves when it is far or thrown, else comes back`() {
        swipe(Offset(500f, 0f)).end(Offset.Zero) shouldBe Offset(1000f, 0f)
        swipe(Offset(-500f, 0f)).end(Offset.Zero) shouldBe Offset(-1000f, 0f)
        swipe(Offset(0f, 50f)).end(Offset.Zero) shouldBe Offset(0f, 100f)
        swipe(Offset(100f, 0f)).end(Offset.Zero) shouldBe null
        swipe(Offset(100f, 0f)).end(Offset(2000f, 0f)) shouldBe Offset(1000f, 0f)
        swipe(Offset(500f, 0f)).end(Offset(-2000f, 0f)) shouldBe null
    }

    @Test
    fun `each swipe chooses its own way`() {
        val swipe = swipe(Offset(100f, 0f))
        swipe.start()
        swipe.move(Offset(0f, 20f))
        swipe.at shouldBe Offset(0f, 20f)
    }
}
