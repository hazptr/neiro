package neiro.reader

import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences.ScaleType
import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class HighQualityPagesTest {

    /** The table's color for a corner of the cube. */
    private fun color(red: Int, green: Int, blue: Int, grayscale: Boolean, inverted: Boolean): List<Float> {
        val data = HighQualityPages.colors(grayscale, inverted)!!.data
        val at = (red + 2 * green + 4 * blue) * 3
        return data.slice(at..at + 2)
    }

    @Test
    fun `no table without a color setting`() {
        HighQualityPages.colors(grayscale = false, inverted = false) shouldBe null
    }

    @Test
    fun `grayscale and inverted colors`() {
        color(1, 0, 0, grayscale = true, inverted = false) shouldBe listOf(0.213f, 0.213f, 0.213f)
        color(1, 0, 0, grayscale = false, inverted = true) shouldBe listOf(0f, 1f, 1f)
        color(1, 0, 0, grayscale = true, inverted = true).forEach { it shouldBe (0.787f plusOrMinus 0.001f) }
        color(1, 1, 1, grayscale = true, inverted = false).forEach { it shouldBe (1f plusOrMinus 0.001f) }
    }

    @Test
    fun `scale types`() {
        fun scale(type: ScaleType, width: Float, height: Float) =
            HighQualityPages.scale(type, width, height, screenWidth = 1000f, screenHeight = 2000f)

        scale(ScaleType.FIT_SCREEN, 500f, 500f) shouldBe null
        scale(ScaleType.STRETCH, 500f, 500f) shouldBe 4f
        scale(ScaleType.STRETCH, 500f, 4000f) shouldBe 2f
        scale(ScaleType.SMART_FIT, 500f, 800f) shouldBe 2f
        scale(ScaleType.SMART_FIT, 800f, 500f) shouldBe 4f
        scale(ScaleType.ORIGINAL_SIZE, 800f, 500f) shouldBe 1f
    }

    @Test
    fun `side padding is on both sides`() {
        HighQualityPages.stripScale(minWidth = 100, sidePadding = 0) shouldBe 1f
        HighQualityPages.stripScale(minWidth = 100, sidePadding = 25) shouldBe 0.5f
        HighQualityPages.stripScale(minWidth = 50, sidePadding = 10) shouldBe (0.4f plusOrMinus 0.001f)
    }
}
