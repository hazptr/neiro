package neiro.gestures

import eu.kanade.tachiyomi.ui.home.DownloadsRoute
import io.kotest.matchers.shouldBe
import neiro.home.HomeTabs
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore

class GesturesTest {

    @Test
    fun `everything starts as it was`() {
        val preferences = GesturePreferences(InMemoryPreferenceStore())
        preferences.doubleTapCover.get() shouldBe CoverAction.PAGE
        preferences.holdCover.get() shouldBe CoverAction.SELECT
        TabGesture.entries.all { preferences.holdTab(it).get() } shouldBe true
    }

    @Test
    fun `holding a cover selects while selecting and without a name beside it`() {
        CoverAction.held(CoverAction.CONTINUE, selecting = false, beside = true) shouldBe CoverAction.CONTINUE
        CoverAction.held(CoverAction.CONTINUE, selecting = true, beside = true) shouldBe CoverAction.SELECT
        CoverAction.held(CoverAction.NOTHING, selecting = false, beside = false) shouldBe CoverAction.SELECT
    }

    @Test
    fun `an action picks its own`() {
        fun picked(action: CoverAction) = action.pick(select = "select", page = "page", read = "read")
        CoverAction.entries.map(::picked) shouldBe listOf("select", "page", "read", null)
    }

    @Test
    fun `every tab but Downloads has its gestures`() {
        TabGesture.entries.map { it.tab }.toSet() shouldBe (HomeTabs.all - DownloadsRoute).toSet()
    }
}
