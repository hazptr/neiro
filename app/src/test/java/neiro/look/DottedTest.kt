package neiro.look

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class DottedTest {

    @Test
    fun `left to right the parts stay as they are`() {
        listOf("Chapter 15", "40%", "吾輩").dotted() shouldBe "Chapter 15 · 40% · 吾輩"
        "3 groups".asPart() shouldBe "3 groups"
        emptyList<String>().dotted() shouldBe ""
    }

    @Test
    fun `right to left each part is on its own`() {
        listOf("الفصل 15", "about ٦ min").dotted() shouldBe "\u2068الفصل 15\u2069 · \u2068about ٦ min\u2069"
        "٣ groups".asPart() shouldBe "\u2068٣ groups\u2069"
    }
}
