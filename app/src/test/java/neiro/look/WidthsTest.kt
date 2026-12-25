package neiro.look

import androidx.compose.ui.unit.dp
import io.kotest.matchers.comparables.shouldBeGreaterThanOrEqualTo
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class WidthsTest {

    @Test
    fun `seven places have a finger's width each`() {
        Widths.places(600.dp, count = 7, touch = 48.dp) / 7 shouldBeGreaterThanOrEqualTo 48.dp
        Widths.places(1280.dp, count = 4, touch = 48.dp) shouldBe 336.dp
    }
}
