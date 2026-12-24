package neiro.story

import androidx.compose.ui.unit.dp
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class PictureHeightTest {
    @Test
    fun `it is 320 where there is room and what is left on a small phone`() {
        pictureHeight(915.dp, 1f) shouldBe 320.dp
        pictureHeight(640.dp, 1f) shouldBe 176.dp
    }

    @Test
    fun `large text takes from it, to an end`() {
        (pictureHeight(700.dp, 1.3f) < pictureHeight(700.dp, 1f)) shouldBe true
        pictureHeight(640.dp, 2f) shouldBe 120.dp
    }
}
