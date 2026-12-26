package neiro.preview

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class FirstOfTest {

    @Test
    fun `one or two names stay, more are counted`() {
        firstOf("Nila Harrow") shouldBe "Nila Harrow"
        firstOf("Nila Harrow, Tomas Vell , Nila Harrow, Ada Winterbourne") shouldBe "Nila Harrow +2"
        firstOf("Harrow, Nila") shouldBe "Harrow, Nila"
        firstOf(" , ") shouldBe null
    }
}
