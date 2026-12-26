package neiro.home

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.kotest.matchers.comparables.shouldBeGreaterThanOrEqualTo
import io.kotest.matchers.comparables.shouldBeLessThanOrEqualTo
import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.shouldBe
import neiro.library.SeriesKey
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.asMangaCover
import java.io.File

class RowSizesTest {

    private val cover = RowSizes.COVER
    private val banner = RowSizes.BANNER

    private fun high(shapes: List<Float>, width: Dp, window: Dp) = RowSizes.height(
        shapes,
        window,
        width,
        width - 32.dp,
        12.dp,
    )

    private fun series(shape: Float?) = HomeSeries(
        mangaId = 1,
        key = SeriesKey(1, ""),
        title = "",
        cover = Manga.create().asMangaCover(),
        chapterId = 1,
        chapterNumber = 1.0,
        chapterName = "",
        page = SavedPage(1, 1, 0.4, 0, null, PageCrop.FULL, File("1.webp"), 0),
        pageShape = shape,
    )

    @Test
    fun `a full row is 42 percent of the window high, within its limits`() {
        val twelve = List(12) { cover }
        high(twelve, 1152.dp, 800.dp) shouldBe 800.dp * 0.42f
        // Upright a second one is in sight
        high(twelve, 672.dp, 1280.dp) shouldBe 672.dp * 0.6f
        high(twelve, 1280.dp, 1280.dp) shouldBe 480.dp
        high(twelve, 800.dp, 412.dp) shouldBe 180.dp
    }

    @Test
    fun `too few grow until the row is full, but not over the window`() {
        val two = listOf(cover, cover)
        high(two, 1152.dp, 800.dp) shouldBe 800.dp * 0.56f
        val three = listOf(cover, banner, cover)
        val high = high(three, 1152.dp, 800.dp)
        val row = three.fold(0.dp) { sum, shape -> sum + RowSizes.width(shape, high, 1120.dp) } + 24.dp
        row.value shouldBe (1120f plusOrMinus 1f)
    }

    @Test
    fun `alone it leaves half of the row to its name, and no window makes it too small`() {
        for ((width, window) in listOf(600.dp to 960.dp, 800.dp to 1280.dp, 1280.dp to 800.dp, 915.dp to 412.dp)) {
            for (shape in listOf(cover, 1f, banner)) {
                val high = high(listOf(shape), width, window)
                high shouldBeGreaterThanOrEqualTo 180.dp
                RowSizes.width(shape, high, width - 32.dp) shouldBeLessThanOrEqualTo (width - 32.dp) * 0.5f + 0.1.dp
            }
        }
    }

    @Test
    fun `the row gives way to the covers under it while it stays large enough`() {
        RowSizes.clearOf(296.dp, room = 230.dp) shouldBe 230.dp
        RowSizes.clearOf(296.dp, room = 400.dp) shouldBe 296.dp
        // Too low for both: scrolling it is
        RowSizes.clearOf(260.dp, room = 120.dp) shouldBe 260.dp
    }

    @Test
    fun `a banner leaves room for the next one`() {
        RowSizes.width(banner, 480.dp, 600.dp) shouldBe 360.dp
        RowSizes.width(cover, 300.dp, 1000.dp) shouldBe 200.dp
    }

    @Test
    fun `each picture has its own shape, and a slice of a page gives way`() {
        fun shape(page: Float?, hasBanner: Boolean) =
            RowSizes.shape(RowSizes.withPageThatFits(series(page)), hasBanner)
        shape(0.7f, hasBanner = true) shouldBe 0.7f
        shape(1f, hasBanner = false) shouldBe 1f
        shape(0.45f, hasBanner = false) shouldBe cover
        shape(1.1f, hasBanner = false) shouldBe cover
        shape(1.1f, hasBanner = true) shouldBe banner
        shape(null, hasBanner = false) shouldBe cover
        // How far it was read stays known
        RowSizes.withPageThatFits(series(1.1f)).share shouldBe 0.4
    }

    @Test
    fun `those in sight load, and one at either side`() {
        val widths = List(12) { 200.dp }
        RowSizes.inSight(widths, 10.dp, from = (-16).dp, width = 800.dp) shouldBe 0..4
        RowSizes.inSight(widths, 10.dp, from = 850.dp, width = 800.dp) shouldBe 3..8
        RowSizes.inSight(widths, 10.dp, from = 1730.dp, width = 800.dp) shouldBe 7..11
        RowSizes.inSight(emptyList(), 10.dp, from = 0.dp, width = 800.dp) shouldBe IntRange.EMPTY
    }
}
