package neiro.home

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class PageShotTest {

    /** A 100 by 200 picture in [margin] with noise inside the given sides. */
    private fun crop(left: Int, top: Int, right: Int, bottom: Int, margin: Int = 0) =
        PageShot.contentOf(100, 200) { x, y ->
            val isNoise = x in left until right && y in top until bottom
            if (!isNoise) {
                margin
            } else if ((x * 7 + y * 13) % 5 < 2) {
                0xFFFFFF
            } else {
                0x808080
            }
        }

    @Test
    fun `margins of one colour are left out, with the row that is half of them`() {
        crop(10, 40, 90, 160) shouldBe PageCrop(0.11, 0.205, 0.89, 0.795)
        crop(0, 40, 100, 200) shouldBe PageCrop(0.0, 0.205, 1.0, 1.0)
        crop(0, 0, 100, 200) shouldBe PageCrop.FULL
    }

    @Test
    fun `a picture with next to nothing on it isn't kept`() {
        crop(0, 0, 0, 0) shouldBe null
        crop(0, 90, 100, 110) shouldBe null
    }

    @Test
    fun `crops survive their column`() {
        val crop = PageCrop(0.1, 0.2, 0.9, 0.8)
        PageCrop.decode(crop.encode()) shouldBe crop
        PageCrop.decode("broken") shouldBe PageCrop.FULL
        PageCrop.decode("0.9,0,0.1,1") shouldBe PageCrop.FULL
    }
}
