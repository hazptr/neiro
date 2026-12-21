package neiro.preview

import io.kotest.matchers.shouldBe
import neiro.preview.GenreLineFit.Companion.MORE
import org.junit.jupiter.api.Test

class GenreLineTest {

    private fun fit(widths: List<Int>, max: Int = 100, maxLines: Int = 2, more: Int = 10) =
        fitGenreLine(widths, dot = 4, max = max, maxLines = maxLines, moreWidth = { more })

    @Test
    fun `all genres that fit show without +N`() {
        val fit = fit(listOf(30, 30, 30))
        fit.lines shouldBe listOf(listOf(0, 1, 2))
        fit.hidden shouldBe 0
    }

    @Test
    fun `genres wrap onto a second line`() {
        val fit = fit(listOf(40, 40, 40, 40))
        fit.lines shouldBe listOf(listOf(0, 1), listOf(2, 3))
        fit.hidden shouldBe 0
    }

    @Test
    fun `past two lines the most that fit with +N show`() {
        // 40+4+40 = 84 per line, no room left for a 20 wide +N after the fourth
        val fit = fit(listOf(40, 40, 40, 40, 40), more = 20)
        fit.lines shouldBe listOf(listOf(0, 1), listOf(2, MORE))
        fit.hidden shouldBe 2
    }

    @Test
    fun `+N takes its dot and room on the last line`() {
        // 40+4+40+4+10 = 98 fits after two genres
        val fit = fit(listOf(40, 40, 40, 40, 40, 40), more = 10)
        fit.lines shouldBe listOf(listOf(0, 1), listOf(2, 3, MORE))
        fit.hidden shouldBe 2
    }

    @Test
    fun `+N counts the genres it stands for`() {
        val widths = listOf(90) + List(10) { 20 }
        val fit = fit(widths)
        fit.lines.flatten().count { it != MORE } + fit.hidden shouldBe widths.size
        fit.lines.size shouldBe 2
    }

    @Test
    fun `expanded shows every genre`() {
        val widths = List(12) { 40 }
        val fit = fit(widths, maxLines = Int.MAX_VALUE)
        fit.hidden shouldBe 0
        fit.lines.flatten() shouldBe widths.indices.toList()
    }

    @Test
    fun `a genre as wide as the line keeps a line to itself`() {
        val fit = fit(listOf(100, 100, 100))
        fit.lines shouldBe listOf(listOf(0), listOf(MORE))
        fit.hidden shouldBe 2
    }
}
