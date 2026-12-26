package neiro.browse

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import kotlin.math.hypot
import kotlin.math.max

class TileIconTest {

    /** Solid inside a square from [start] to the same distance from the end, with corners of [radius]. */
    private fun tile(size: Int, start: Int, radius: Int, shadow: Int = 0) = { x: Int, y: Int ->
        val low = start + radius
        val high = size - 1 - start - radius
        val dx = max(max(low - x, x - high), 0)
        val dy = max(max(low - y, y - high), 0)
        val inside = x in start until size - start && y in start until size - start
        if (inside && hypot(dx.toFloat(), dy.toFloat()) <= radius) 255 else shadow
    }

    @Test
    fun `a tile with a margin is cut out inside its rim`() {
        findTile(192, tile(192, 20, 12, shadow = 60)) shouldBe Tile(22, 148)
        findTile(48, tile(48, 5, 3)) shouldBe Tile(6, 36)
    }

    @Test
    fun `an icon that fills its square stays whole`() {
        findTile(96, tile(96, 0, 0)) shouldBe Tile(0, 96)
        findTile(96, tile(96, 0, 12)) shouldBe Tile(0, 96)
    }

    @Test
    fun `round icons, logos and empty ones are no tiles`() {
        findTile(96, tile(96, 8, 40)) shouldBe null
        findTile(96) { x, y -> if (x in 40..56 || y in 40..56) 255 else 0 } shouldBe null
        findTile(96, tile(96, 30, 4)) shouldBe null
        findTile(96) { _, _ -> 0 } shouldBe null
    }

    @Test
    fun `a tile that isn't in the middle is none`() {
        findTile(96) { x, y -> if (x in 4..80 && y in 14..90) 255 else 0 } shouldBe null
    }
}
