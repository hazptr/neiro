package neiro.app

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class LineRunTest {

    @Test
    fun `the run waits until the logo is drawn`() {
        LineRun.timeLeft(startedAt = 10_000, duration = 500, now = 10_200) shouldBe 300
        LineRun.timeLeft(startedAt = 10_000, duration = 500, now = 12_000) shouldBe 0
    }

    @Test
    fun `a logo that wasn't animated is not waited for`() {
        LineRun.timeLeft(startedAt = 0, duration = 500, now = 1_798_000_000_000) shouldBe 0
    }

    @Test
    fun `a clock set back doesn't hold the splash`() {
        LineRun.timeLeft(startedAt = 3_600_000, duration = 500, now = 1_000) shouldBe 500
    }
}
