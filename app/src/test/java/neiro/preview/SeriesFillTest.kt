package neiro.preview

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class SeriesFillTest {

    private var now = 1_000L
    private fun fill(startsLoading: Boolean, reducedMotion: Boolean = false) =
        SeriesFill(reducedMotion, startsLoading) { now }

    @Test
    fun `a series opened with its details never animates in`() {
        val fill = fill(startsLoading = false)
        fill.update(initialized = true, refreshing = true)
        fill.update(initialized = true, refreshing = false)
        fill.phase shouldBe SeriesFill.Phase.Static
        fill.revealsNew shouldBe false
        fill.animatesSize shouldBe false
    }

    @Test
    fun `details landing fill in stagger order`() {
        val fill = fill(startsLoading = true)
        // The first state comes before the refresh starts: not a finished refresh
        fill.update(initialized = false, refreshing = false)
        fill.loading shouldBe true
        fill.update(initialized = false, refreshing = true)
        now = 2_000L
        fill.update(initialized = true, refreshing = true)
        fill.phase shouldBe SeriesFill.Phase.Filling
        fill.failed shouldBe false
        fill.revealsNew shouldBe true
        fill.delayFor(SeriesFill.SLOT_AUTHOR) shouldBe SeriesFill.STAGGER_MS
        now = 2_100L
        fill.delayFor(SeriesFill.SLOT_DESCRIPTION) shouldBe 5 * SeriesFill.STAGGER_MS - 100
        fill.delayFor(SeriesFill.SLOT_AUTHOR) shouldBe 0L
        fill.refreshOver shouldBe false
        fill.update(initialized = true, refreshing = false)
        fill.refreshOver shouldBe true
    }

    @Test
    fun `a refresh ending without details fails fast`() {
        val fill = fill(startsLoading = true)
        fill.update(initialized = false, refreshing = true)
        fill.update(initialized = false, refreshing = false)
        fill.phase shouldBe SeriesFill.Phase.Filling
        fill.failed shouldBe true
        fill.lineMs shouldBe SeriesFill.FAIL_MS
        fill.delayFor(SeriesFill.SLOT_GENRES) shouldBe 0L
    }

    @Test
    fun `an error reported before any refresh state fails`() {
        val fill = fill(startsLoading = true)
        fill.update(initialized = false, refreshing = false)
        fill.refreshFailed()
        fill.failed shouldBe true
        fill.phase shouldBe SeriesFill.Phase.Filling
    }

    @Test
    fun `a refresh that never starts stops the wait`() {
        val fill = fill(startsLoading = true)
        fill.update(initialized = false, refreshing = false)
        fill.giveUpIfIdle()
        fill.failed shouldBe true
        fill.loading shouldBe false
    }

    @Test
    fun `reduced motion switches without animating`() {
        val fill = fill(startsLoading = true, reducedMotion = true)
        fill.animatesSize shouldBe false
        fill.update(initialized = false, refreshing = true)
        fill.update(initialized = true, refreshing = true)
        fill.phase shouldBe SeriesFill.Phase.Filling
        fill.revealsNew shouldBe false
        fill.animatesSize shouldBe false
    }
}
