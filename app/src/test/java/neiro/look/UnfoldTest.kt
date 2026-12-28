package neiro.look

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class UnfoldTest {

    @Test
    fun `what follows is drawn right under what is open`() {
        bandsOf(listOf(Gap(top = 300f, height = 400f, share = 0.25f)), height = 1000f) shouldContainExactly listOf(
            Band(top = 0f, foot = 400f, up = 0f, share = 0.25f),
            Band(top = 400f, foot = 1000f, up = 300f, share = 1f),
        )
    }

    @Test
    fun `it is where it was at first and in its place at last`() {
        bandsOf(listOf(Gap(300f, 400f, 0f)), 1000f).last() shouldBeBand Band(300f, 1000f, up = 400f, share = 1f)
        bandsOf(listOf(Gap(300f, 400f, 1f)), 1000f).last() shouldBeBand Band(700f, 1000f, up = 0f, share = 1f)
    }

    @Test
    fun `two on their way add up`() {
        val gaps = listOf(Gap(600f, 100f, 0f), Gap(100f, 200f, 0.5f))
        bandsOf(gaps, 1000f) shouldContainExactly listOf(
            Band(0f, 200f, 0f, 0.5f),
            Band(200f, 500f, 100f, 0f),
            Band(500f, 1000f, 200f, 1f),
        )
    }

    @Test
    fun `one that began over the screen or is in another keeps the rest in order`() {
        val gaps = listOf(Gap(-500f, 400f, 0.5f), Gap(-400f, 100f, 0f))
        bandsOf(gaps, 1000f) shouldContainExactly listOf(
            Band(0f, 0f, 0f, 0.5f),
            Band(0f, 1000f, 200f, 1f),
        )
    }

    @Test
    fun `something is there until it is shut, at once where no page is shown`() {
        val unfolds = PaneUnfolds { null }
        val slot = UnfoldSlot(isThere = false)
        slot.show(true, unfolds)
        slot.isListed shouldBe true
        slot.show(false, unfolds)
        slot.isListed shouldBe false
        unfolds.isMoving shouldBe false
    }

    private infix fun Band.shouldBeBand(other: Band) = listOf(this) shouldContainExactly listOf(other)
}
