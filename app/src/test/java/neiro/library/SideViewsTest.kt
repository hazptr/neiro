package neiro.library

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class SideViewsTest {

    @Test
    fun `large counts are said in thousands`() {
        short(645) shouldBe "645"
        short(12_604) shouldBe "12K"
    }
}
