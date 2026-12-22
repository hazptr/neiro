package neiro.tour

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class FeatureTourTest {

    private val window = IntSize(1080, 2400)
    private val filter = Rect(900f, 100f, 1000f, 200f)
    private val chips = Rect(0f, 1200f, 1080f, 1300f)
    private val solo = Rect(40f, 1210f, 300f, 1290f)

    @Test
    fun `the series page plays its steps in their order`() {
        val bounds = mapOf(
            TourTarget.ChapterFilter to filter,
            TourTarget.QuickChips to chips,
            TourTarget.SoloChip to solo,
        )
        pendingSteps(TourScope.Series, emptySet(), bounds, window) shouldBe
            listOf(TourStep.QuickChips, TourStep.ShowOnly, TourStep.AllSettings)
    }

    @Test
    fun `without the chip row only the filter step can play`() {
        pendingSteps(TourScope.Series, emptySet(), mapOf(TourTarget.ChapterFilter to filter), window) shouldBe
            listOf(TourStep.AllSettings)
    }

    @Test
    fun `seen steps and targets off screen don't play`() {
        val below = Rect(0f, 2350f, 1080f, 2450f)
        val bounds = mapOf(
            TourTarget.ChapterFilter to filter,
            TourTarget.QuickChips to below,
            TourTarget.SoloChip to solo,
        )
        pendingSteps(TourScope.Series, setOf("AllSettings"), bounds, window) shouldBe listOf(TourStep.ShowOnly)
    }

    @Test
    fun `each scope plays only its own steps, the home screen's top to bottom`() {
        val bounds = mapOf(
            TourTarget.TabBar to Rect(0f, 2200f, 1080f, 2300f),
            TourTarget.LibraryViews to Rect(0f, 100f, 1080f, 200f),
            TourTarget.ChapterFilter to filter,
        )
        pendingSteps(TourScope.Home, emptySet(), bounds, window) shouldBe
            listOf(TourStep.LibraryViews, TourStep.ViewMenu, TourStep.TabBar)
        pendingSteps(TourScope.Series, emptySet(), bounds, window) shouldBe listOf(TourStep.AllSettings)
    }

    @Test
    fun `steps sharing a target play in declared order`() {
        val bounds = mapOf(TourTarget.LibraryViews to Rect(0f, 100f, 1080f, 200f))
        pendingSteps(TourScope.Home, setOf("LibraryViews"), bounds, window) shouldBe listOf(TourStep.ViewMenu)
        pendingSteps(TourScope.Home, emptySet(), bounds, window) shouldBe
            listOf(TourStep.LibraryViews, TourStep.ViewMenu)
    }
}
