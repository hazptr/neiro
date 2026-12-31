package neiro.track

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TestTimeSource

/** When a tap isn't meant for the row it lands on. */
class RowMovesTest {
    private val clock = TestTimeSource()
    private val moves = RowMoves(clock)

    @Test
    fun `a row that came in on top holds taps up for a moment`() {
        moves.placed(mapOf("a" to 0, "b" to 1), start = 100)
        moves.isJustNow shouldBe false
        moves.placed(mapOf("new" to 0, "a" to 1, "b" to 2), start = 100)
        moves.isJustNow shouldBe true
        clock += 299.milliseconds
        moves.isJustNow shouldBe true
        clock += 1.milliseconds
        moves.isJustNow shouldBe false
    }

    @Test
    fun `scrolling and one that comes in below don't`() {
        moves.placed(mapOf("a" to 0, "b" to 1), start = 100)
        moves.placed(mapOf("b" to 1, "c" to 2), start = 100)
        moves.placed(mapOf("b" to 1, "c" to 2, "d" to 3), start = 100)
        moves.isJustNow shouldBe false
    }

    @Test
    fun `what goes away over the list moves it too`() {
        moves.placed(mapOf("a" to 0), start = 100)
        moves.placed(mapOf("a" to 0), start = 60)
        moves.isJustNow shouldBe true
    }
}
