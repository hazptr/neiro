package neiro.look

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.kotest.matchers.comparables.shouldBeGreaterThanOrEqualTo
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class WidthsTest {

    private fun read(of: Dp, count: Int) = Widths.read(of, Widths.places(of, count, 48.dp))

    @Test
    fun `four places leave a series' buttons their width`() {
        read(1280.dp, count = 4) shouldBe Widths.foot(1280.dp)
        read(800.dp, count = 4) shouldBe Widths.foot(800.dp)
    }

    @Test
    fun `seven places leave room to read on`() {
        listOf(600.dp, 800.dp, 1280.dp).forEach { read(it, count = 7) shouldBeGreaterThanOrEqualTo 240.dp }
        // A finger's width for each
        Widths.places(600.dp, count = 7, touch = 48.dp) / 7 shouldBeGreaterThanOrEqualTo 48.dp
    }
}
