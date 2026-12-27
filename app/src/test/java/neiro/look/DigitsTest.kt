package neiro.look

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import java.util.Locale

class DigitsTest {

    private val before = Locale.getDefault()

    @AfterEach
    fun reset() = Locale.setDefault(before)

    @Test
    fun `digits are the ones of the locale`() {
        Locale.setDefault(Locale.forLanguageTag("ar-EG"))
        "10.5-A".localDigits() shouldBe "١٠.٥-A"
        "١٠".localDigits() shouldBe "١٠"
    }

    @Test
    fun `western digits stay`() {
        Locale.setDefault(Locale.ENGLISH)
        "10.5-A".localDigits() shouldBe "10.5-A"
    }
}
