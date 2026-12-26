package neiro.look

import io.kotest.matchers.floats.shouldBeBetween
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class LoadingFillTest {

    private val fill = LoadingFill()

    @Test
    fun `a sign that comes back starts at what is there`() {
        fill.step(0.6f, 1000)

        fill.share shouldBe 0.6f
        fill.known shouldBe 1f
    }

    @Test
    fun `a step is eased over the frames that follow`() {
        fill.step(0f, 1000)
        fill.step(0.5f, 1016)
        fill.share.shouldBeBetween(0.01f, 0.2f, 0f)
        fill.known.shouldBeBetween(0.01f, 0.3f, 0f)

        for (time in 1032L..3000 step 16) fill.step(0.5f, time)
        fill.share.shouldBeBetween(0.499f, 0.5f, 0f)
    }

    @Test
    fun `a new download starts empty at once`() {
        fill.step(0.9f, 1000)
        fill.step(0f, 1016)

        fill.share shouldBe 0f
    }

    @Test
    fun `an unknown size is nothing known`() {
        fill.step(-0.01f, 1000)

        fill.share shouldBe 0f
        fill.known shouldBe 0f
    }

    @Test
    fun `with animations off it is where the download is`() {
        fill.step(0f, null)
        fill.step(0.5f, null)

        fill.share shouldBe 0.5f
    }
}
