package neiro.home

import androidx.compose.ui.unit.Density
import io.kotest.matchers.shouldBe
import neiro.home.HomeFit.Companion.homeFit
import org.junit.jupiter.api.Test

/** At one pixel to a dp. The room is the window's without the tabs, the navigation bar, the name, Continue and the words. */
class HomeFitTest {

    @Test
    fun `all of it shows on the usual phones`() {
        fit(412, 633) shouldBe HomeFit(picture = 258, cover = 112, hasStrip = true)
        fit(393, 542, strip = 110, next = 92) shouldBe HomeFit(picture = 196, cover = 96, hasStrip = true)
        fit(360, 518) shouldBe HomeFit(picture = 180, cover = 87, hasStrip = true)
        fit(360, 485, strip = 110, next = 88) shouldBe HomeFit(picture = 167, cover = 80, hasStrip = true)
    }

    @Test
    fun `the covers being read go on a short one`() {
        fit(360, 358) shouldBe HomeFit(picture = 158, cover = 73, hasStrip = false)
    }

    @Test
    fun `the picture gets what isn't needed, up to a whole page`() {
        fit(412, 633, strip = 0) shouldBe HomeFit(picture = 375, cover = 112, hasStrip = false)
        fit(412, 633, next = null) shouldBe HomeFit(picture = 508, cover = 0, hasStrip = true)
        fit(412, 700, strip = 0, next = null) shouldBe HomeFit(picture = 600, cover = 0, hasStrip = false)
    }

    @Test
    fun `nothing gets too small to see`() {
        fit(360, 200) shouldBe HomeFit(picture = 133, cover = 64, hasStrip = false)
    }

    @Test
    fun `no more than the room is taken at any height`() {
        for (density in listOf(1.5f, 2f, 2.625f, 3f, 3.5f)) {
            fun px(dp: Int) = (dp * density).toInt()
            for (room in px(380)..px(700)) {
                val fit = Density(density).homeFit(px(360), top = px(24), room, strip = px(117), next = px(90))
                val covers = fit.cover * 3 / 2f
                (fit.picture + (if (fit.hasStrip) px(117) else 0) + px(90) + covers <= room) shouldBe true
            }
        }
    }

    private fun fit(width: Int, room: Int, strip: Int = 117, next: Int? = 90) =
        Density(1f).homeFit(width, top = 24, room, strip, next)
}
