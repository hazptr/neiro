package neiro.home

import androidx.compose.ui.unit.dp
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class TabBarMetricsTest {

    private val metrics = TabBarMetrics.of(TabBarSize.DEFAULT, labels = true)

    @Test
    fun `a 320 dp bar keeps a large-font label for five tabs`() {
        // 320 dp less the controls' margins; "Library" at font scale 1.3, its gap and slack
        metrics.fitting(296.dp, 5, 67.dp).labels shouldBe true
    }

    @Test
    fun `the selected tab's ends narrow before the label goes`() {
        val fitted = metrics.fitting(286.dp, 5, 67.dp)
        fitted.labels shouldBe true
        fitted.selectedPadding shouldBe metrics.padding
    }

    @Test
    fun `the label goes when the tabs would get too narrow`() {
        metrics.fitting(224.dp, 5, 67.dp).labels shouldBe false
    }

    @Test
    fun `a wide bar leaves the metrics as they are`() {
        metrics.fitting(400.dp, 5, 67.dp) shouldBe metrics
    }

    @Test
    fun `beside a round button at 320 dp five tabs fit`() {
        metrics.fits(224.dp, 5) shouldBe true
    }

    @Test
    fun `too narrow for five tabs at all`() {
        metrics.fits(152.dp, 5) shouldBe false
    }

    @Test
    fun `no tabs always fit`() {
        metrics.fits(0.dp, 0) shouldBe true
    }

    @Test
    fun `the label's slack is a pixel per tab and one more`() {
        TabBarMetrics.labelSlack(5, density = 2f) shouldBe 3.dp
        TabBarMetrics.labelSlack(4, density = 2.5f) shouldBe 2.dp
        TabBarMetrics.labelSlack(5, density = 1f) shouldBe 6.dp
    }
}
