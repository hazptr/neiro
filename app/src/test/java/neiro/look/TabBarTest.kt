package neiro.look

import androidx.compose.ui.unit.dp
import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class TabBarTest {

    @Test
    fun `the tab shown takes what its name needs`() {
        TabWidths.of(room = 400.dp, count = 5, icon = 72.dp, name = 60.dp) shouldBe TabWidths(132.dp, named = true)
    }

    @Test
    fun `it is never narrower than the others`() {
        TabWidths.of(room = 480.dp, count = 3, icon = 60.dp, name = 40.dp) shouldBe TabWidths(160.dp, named = true)
        TabWidths.of(room = 480.dp, count = 3, icon = 60.dp, name = null) shouldBe TabWidths(160.dp, named = false)
    }

    @Test
    fun `the name goes when the others would get too narrow`() {
        TabWidths.of(room = 260.dp, count = 6, icon = 72.dp, name = 60.dp).named shouldBe false
        TabWidths.of(room = 312.dp, count = 6, icon = 72.dp, name = 60.dp).named shouldBe true
    }

    @Test
    fun `the tabs fill the bar and hold the mark wherever it is`() {
        for (at in listOf(0f, 0.3f, 1f, 2.5f, 4f)) {
            val spots = BarSpots(at, picked = 140f, other = 60f, count = 5, icon = 24f)
            (0 until 5).map { spots.width(it) }.sum() shouldBe (380f plusOrMinus 0.01f)
            (spots.from >= 0 && spots.to <= 380.01f) shouldBe true
        }
        BarSpots(2f, picked = 140f, other = 60f, count = 5, icon = 24f).run {
            from shouldBe 120f
            to shouldBe 260f
        }
    }
}
