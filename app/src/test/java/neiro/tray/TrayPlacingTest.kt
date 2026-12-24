package neiro.tray

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class TrayPlacingTest {

    @Test
    fun `the tray comes after the whole row`() {
        TrayPlacing.after(index = 0, span = 3, count = 10) shouldBe 3
        TrayPlacing.after(index = 2, span = 3, count = 10) shouldBe 3
        TrayPlacing.after(index = 3, span = 3, count = 10) shouldBe 6
    }

    @Test
    fun `a last row that isn't full ends with the list`() {
        TrayPlacing.after(index = 9, span = 3, count = 10) shouldBe 10
        TrayPlacing.after(index = 0, span = 3, count = 2) shouldBe 2
        TrayPlacing.after(index = 5, span = 0, count = 10) shouldBe 6
    }

    @Test
    fun `a row moves only for a tray that doesn't fit`() {
        fun lift(rowTop: Int) =
            TrayPlacing.lift(rowTop, rowTop + 500, height = 620, top = 0, bottom = 2000)
        lift(300) shouldBe 0
        lift(880) shouldBe 0
        lift(1000) shouldBe 120
        // Where even the top isn't high enough, half of the row goes
        TrayPlacing.lift(100, 1500, height = 1500, top = 0, bottom = 2000) shouldBe 800
        TrayPlacing.lift(100, 1500, height = 1500, top = -150, bottom = 2000) shouldBe 950
    }
}
