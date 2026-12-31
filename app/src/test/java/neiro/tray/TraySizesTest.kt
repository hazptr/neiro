package neiro.tray

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.kotest.matchers.comparables.shouldBeLessThan
import io.kotest.matchers.shouldBe
import neiro.look.TRAY_BUTTON
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.Manga

class TraySizesTest {

    private val full = 220.dp

    @Test
    fun `only a series started and read page by page has a page`() {
        series(read = 3).hasPage shouldBe true
        series(read = 10).hasPage shouldBe true
        // Its first chapter is begun
        series(read = 0, lastRead = 1).hasPage shouldBe true
        series(read = 0).hasPage shouldBe false
        series(read = 0, total = 0).hasPage shouldBe false
        series(read = 3, isPaged = false).hasPage shouldBe false
    }

    @Test
    fun `a page has its height whatever is said beside it`() {
        sizes().of(series(read = 3)) shouldBe full
        sizes().of(series(read = 3, about = null)) shouldBe full
        sizes().of(null) shouldBe full
    }

    @Test
    fun `without a page it is as low as what it says`() {
        val told = sizes().of(series(read = 0))
        told shouldBeLessThan full
        // Three lines of 10 and the gap over them
        sizes().of(series(read = 0, about = null)) shouldBe told - 36.dp
        sizes().of(series(read = 0, about = "One line")) shouldBe told - 20.dp
        // One begun says a line less
        sizes().of(series(read = 3, isPaged = false)) shouldBe told - 10.dp
    }

    @Test
    fun `without a button there is no room for one`() {
        val button = TRAY_BUTTON + LOW_GAP
        val reading = sizes().of(series(read = 3, isPaged = false))
        sizes().of(series(read = 10, isPaged = false)) shouldBe reading - button
        sizes().of(series(read = 0, total = 0)) shouldBe sizes().of(series(read = 0)) - button
    }

    @Test
    fun `what the source answers changes nothing`() {
        val asked = sizes().of(series(read = 0, total = 0, about = null), isAskedFor = true)
        sizes().of(series(read = 0, about = "One line"), isAskedFor = true) shouldBe asked
        sizes().of(series(read = 0), isAskedFor = true) shouldBe asked
        asked shouldBe sizes().of(series(read = 0))
    }

    @Test
    fun `it is never higher than one with a page`() {
        sizes(line = 40.dp).of(series(read = 0)) shouldBe full
    }

    private fun sizes(line: Dp = 10.dp): TraySizes {
        val height = { text: String, lines: Int -> line * text.lines().size.coerceAtMost(lines) }
        return TraySizes(picture = 120.dp, full = full, nameHeight = height, textHeight = height)
    }

    private fun series(
        read: Int,
        total: Int = 10,
        lastRead: Long? = if (read > 0) 1 else null,
        isPaged: Boolean = true,
        about: String? = "One\nTwo\nThree\nFour",
    ) = TraySeries(
        manga = Manga.create().copy(title = "Copper Garden", description = about),
        read = read,
        total = total,
        lastRead = lastRead,
        language = "en",
        isPaged = isPaged,
    )
}
