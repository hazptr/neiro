package neiro.scroll

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.util.Locale

class LabelsTest {

    @Test
    fun `names go by their first letter`() {
        val letters = Letters(Locale.ENGLISH)
        fun first(name: String) = letters.first(name)
        first("amber") shouldBe "A"
        first(" Éclair") shouldBe "E"
        first("100 days") shouldBe "#"
        first("“Quoted”") shouldBe "#"
        first("가나") shouldBe "가"
        first("Йод") shouldBe "Й"
        first("  ") shouldBe null
        // An emoji is one character of two halves
        first("🌙 Moon") shouldBe "#"
        Letters(Locale.forLanguageTag("sv")).first("Ånga") shouldBe "Å"
    }

    @Test
    fun `sections stand by the letters where there are several`() {
        fun section(name: String) = ListSection("h-$name", name, listOf("$name-1" to "amber", "$name-2" to "Birch"))
        sectionLabels(listOf(section("English")), Locale.ENGLISH) shouldBe
            mapOf("h-English" to "English", "English-1" to "A", "English-2" to "B")
        val two = sectionLabels(listOf(section("English"), section("French")), Locale.ENGLISH)
        two["h-French"] shouldBe "French"
        two["French-2"] shouldBe "B · French"
    }
}
