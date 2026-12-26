package neiro.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class BesidePictureTest {

    private val window = Size(1000f, 2000f)

    /** As wide as the window at a scale of 2, and 1500 high there. */
    private val picture = Size(500f, 750f)

    private fun beside(x: Float, y: Float, at: Offset = Offset.Zero, scale: Float = 2f) =
        isBeside(Offset(x / window.width, y / window.height), window, picture, at, scale)

    @Test
    fun `over and under a picture that fills the width`() {
        beside(500f, 240f) shouldBe true
        beside(500f, 260f) shouldBe false
        beside(10f, 1000f) shouldBe false
        beside(500f, 1740f) shouldBe false
        beside(500f, 1760f) shouldBe true
    }

    @Test
    fun `zoomed in there is nothing beside it, zoomed out more`() {
        beside(5f, 5f, scale = 4f) shouldBe false
        beside(200f, 1000f, scale = 1f) shouldBe true
        beside(300f, 1000f, scale = 1f) shouldBe false
    }

    @Test
    fun `a picture that was moved`() {
        // 100 down
        val at = Offset(0f, 100f / 2000f / 2f)
        beside(500f, 340f, at) shouldBe true
        beside(500f, 1840f, at) shouldBe false
    }
}
