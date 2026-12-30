package neiro.look

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class UnderFieldTest {
    private val from = UnderField()

    private fun at(field: IntRect, height: Int): IntOffset =
        from.calculatePosition(field, IntSize(1000, 2000), LayoutDirection.Ltr, IntSize(900, height))

    @Test
    fun `it hangs under the field`() {
        at(IntRect(50, 400, 950, 500), height = 600) shouldBe IntOffset(50, 500)
        from.transformOrigin.pivotFractionY shouldBe 0f
    }

    @Test
    fun `without room it stands on it and opens upwards`() {
        at(IntRect(50, 1700, 950, 1800), height = 600) shouldBe IntOffset(50, 1100)
        from.transformOrigin.pivotFractionY shouldBe 1f
    }

    @Test
    fun `with room nowhere it stays under it`() {
        at(IntRect(50, 400, 950, 500), height = 1900) shouldBe IntOffset(50, 500)
    }
}
