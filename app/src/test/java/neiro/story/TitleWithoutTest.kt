package neiro.story

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class TitleWithoutTest {

    @Test
    fun `the number the row shows goes from the title`() {
        titleWithout("Chapter 12 - Low tide", "12") shouldBe "Low tide"
        titleWithout("Ch.012: Low tide", "12") shouldBe "Low tide"
        titleWithout("Episode 7", "7") shouldBe ""
        titleWithout("12. Low tide", "12") shouldBe "Low tide"
        titleWithout("12", "12") shouldBe ""
        titleWithout("Chapter 19a - Low tide", "19a") shouldBe "Low tide"
    }

    @Test
    fun `other numbers and names stay`() {
        titleWithout("Chapter 12.5 - Low tide", "12") shouldBe "Chapter 12.5 - Low tide"
        titleWithout("Chapter 121", "12") shouldBe "Chapter 121"
        titleWithout("100 days", "100") shouldBe "100 days"
        titleWithout("Vol.2 Ch.12 - Low tide", "12") shouldBe "Vol.2 Ch.12 - Low tide"
        titleWithout("Special", null) shouldBe "Special"
    }
}
