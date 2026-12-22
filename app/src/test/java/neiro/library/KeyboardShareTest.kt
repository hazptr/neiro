package neiro.library

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class KeyboardShareTest {

    @Test
    fun `down is 0 and up is 1`() {
        keyboardShare(ime = 0, navigation = 0, source = 0, target = 0) shouldBe 0f
        keyboardShare(ime = 130, navigation = 130, source = 130, target = 130) shouldBe 0f
        keyboardShare(ime = 900, navigation = 130, source = 900, target = 900) shouldBe 1f
    }

    @Test
    fun `follows the keyboard both ways`() {
        keyboardShare(ime = 515, navigation = 130, source = 0, target = 900) shouldBe 0.5f
        keyboardShare(ime = 515, navigation = 130, source = 900, target = 0) shouldBe 0.5f
    }

    @Test
    fun `stays within 0 to 1`() {
        keyboardShare(ime = 0, navigation = 130, source = 0, target = 900) shouldBe 0f
        keyboardShare(ime = 950, navigation = 130, source = 900, target = 900) shouldBe 1f
    }
}
