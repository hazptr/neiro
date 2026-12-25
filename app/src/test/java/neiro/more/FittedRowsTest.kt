package neiro.more

import androidx.compose.ui.unit.dp
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class FittedRowsTest {
    @Test
    fun `all of it is full size where there is room`() {
        fitMore(1200.dp) shouldBe MoreFit(56.dp, 32.dp)
    }

    @Test
    fun `rows and logo give up height to fit`() {
        fitMore(764.dp) shouldBe MoreFit(52.dp, 12.dp)
    }

    @Test
    fun `the logo goes before rows get too low`() {
        fitMore(654.dp) shouldBe MoreFit(50.dp, null)
    }

    @Test
    fun `rows stay high enough to tap`() {
        fitMore(300.dp) shouldBe MoreFit(48.dp, null)
    }
}
