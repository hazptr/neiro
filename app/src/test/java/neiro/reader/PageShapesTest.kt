package neiro.reader

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class PageShapesTest {

    private fun pages(width: Int, vararg heights: Int) = heights.map { PageSize(width, it) }

    private fun same(count: Int, width: Int, height: Int) = List(count) { PageSize(width, height) }

    /** What the pages come to as they arrive one by one, and after how many. */
    private fun judge(sizes: List<PageSize>): Pair<PageShape?, Int> {
        for (count in 1..sizes.size) PageShapes.of(sizes.take(count), all = false)?.let { return it to count }
        return PageShapes.of(sizes, all = true) to sizes.size
    }

    @Test
    fun `long pieces are a strip, told by three`() {
        judge(pages(800, 5000, 7200, 6100, 9000)) shouldBe (PageShape.STRIP to 3)
        judge(same(10, 720, 2000)) shouldBe (PageShape.STRIP to 3)
    }

    @Test
    fun `short pieces of any height are a strip`() {
        judge(pages(720, 1250, 1280, 870, 1460, 1975, 880)).first shouldBe PageShape.STRIP
        judge(pages(800, 700, 780, 930, 1020, 1170, 660, 520)).first shouldBe PageShape.STRIP
    }

    @Test
    fun `pieces cut evenly are a strip when no book has their shape`() {
        judge(same(10, 800, 1280)).first shouldBe PageShape.STRIP
        judge(same(10, 690, 1200)).first shouldBe PageShape.STRIP
        judge(same(10, 800, 1000)).first shouldBe PageShape.UNSURE
    }

    @Test
    fun `book pages are pages, scanned, resized or with double pages`() {
        judge(same(10, 1125, 1600)) shouldBe (PageShape.PAGES to 5)
        val scans = listOf(940, 951, 938, 1985, 944, 950, 933).map { PageSize(it, 1400) }
        judge(scans).first shouldBe PageShape.PAGES
        // Doubles as wide as the others
        judge(pages(800, 1150, 570, 1150, 1148, 570, 1150, 1152)).first shouldBe PageShape.PAGES
        judge(pages(750, 1026, 1074, 1102, 1140, 1082, 1174)).first shouldBe PageShape.PAGES
        // Of two scans
        val mixed = List(8) { if (it % 2 == 0) PageSize(960, 1470) else PageSize(1470, 2220) }
        judge(mixed).first shouldBe PageShape.PAGES
    }

    @Test
    fun `a page of another height among pages doesn't make a strip`() {
        judge(pages(760, 1100, 1100, 1600, 1100, 1100, 1100, 1100, 1100, 1100, 1100)).first shouldBe PageShape.PAGES
    }

    @Test
    fun `tall pages of four panels, each scanned on its own, are no strip`() {
        val pages = listOf(508, 506, 519, 512, 494, 543).map { PageSize(it, 1470) }
        judge(pages).first shouldBe PageShape.UNSURE
    }

    @Test
    fun `too few pages say nothing, but one long image does`() {
        judge(same(1, 1100, 1600)).first shouldBe null
        judge(listOf(PageSize(1000, 1000), PageSize(1200, 800), PageSize(1100, 1600))).first shouldBe null
        judge(same(2, 1100, 1600)).first shouldBe PageShape.PAGES
        judge(same(1, 800, 20000)).first shouldBe PageShape.STRIP
        PageShapes.of(emptyList(), all = true) shouldBe null
    }

    @Test
    fun `measures from the page it opens on, without the first and the last`() {
        val pages = (0..<30).toList()
        PageShapes.toMeasure(pages, at = 0) shouldBe (1..10).toList()
        PageShapes.toMeasure(pages, at = 12) shouldBe (12..21).toList()
        PageShapes.toMeasure(pages, at = 26) shouldBe listOf(26, 27, 28, 25, 24, 23, 22, 21, 20, 19)
        PageShapes.toMeasure(listOf(0, 1, 2), at = 0) shouldBe listOf(0, 1, 2)
        PageShapes.toMeasure(emptyList<Int>(), at = 0) shouldBe emptyList()
    }
}
