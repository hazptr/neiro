package neiro.look

import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import eu.kanade.tachiyomi.ui.home.HomeRoute
import eu.kanade.tachiyomi.ui.home.TopLevelRoute
import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import neiro.home.HomeBars
import org.junit.jupiter.api.Test

class BarScrollTest {

    private val bars = BarScroll { 80 }.apply { height = 100 }

    private fun BarScroll.scroll(down: Float, left: Float = 0f) {
        val _ = connection.onPostScroll(Offset(0f, -down), Offset(0f, left), NestedScrollSource.UserInput)
    }

    /** Runs [block] with the bars settling after each scroll, at 60 frames a second. */
    private fun settling(bars: BarScroll, block: suspend CoroutineScope.(suspend () -> Unit) -> Unit) = runTest {
        withContext(Frames(this)) {
            val job = launch { bars.settle() }
            suspend fun lift() {
                val _ = bars.connection.onPostFling(Velocity.Zero, Velocity.Zero)
                repeat(40) {
                    Snapshot.sendApplyNotifications()
                    delay(16)
                }
            }
            block(::lift)
            job.cancel()
        }
    }

    private class Frames(private val scope: TestScope) : MonotonicFrameClock {
        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
            delay(16)
            return onFrame(scope.currentTime * 1_000_000)
        }
    }

    @Test
    fun `both go with the list by the same share and come back as it turns`() {
        bars.scroll(50f)
        bars.headerGone() shouldBe 50f
        bars.footGone() shouldBe 0.5f
        bars.scroll(400f)
        bars.headerGone() shouldBe 100f
        bars.footGone() shouldBe 1f
        bars.scroll(-30f)
        bars.headerGone() shouldBe (70f plusOrMinus 0.01f)
        bars.footGone() shouldBe (0.7f plusOrMinus 0.01f)
    }

    @Test
    fun `at the top of the list they are there`() {
        bars.scroll(400f)
        bars.scroll(-10f, left = 5f)
        bars.headerGone() shouldBe 0f
        bars.footGone() shouldBe 0f
    }

    @Test
    fun `they stay where they are to`() {
        bars.stays = true
        bars.scroll(400f)
        bars.headerGone() shouldBe 0f
        bars.footGone() shouldBe 0f
    }

    @Test
    fun `a header lower on its page goes once it is up`() {
        bars.start = { 300 }
        bars.scroll(320f)
        bars.headerGone() shouldBe 20f
        bars.footGone() shouldBe 1f
    }

    @Test
    fun `a swipe to a list at its top brings them`() {
        bars.scroll(400f)
        bars.brought = { 0.25f }
        bars.headerGone() shouldBe 75f
        bars.footGone() shouldBe 0.75f
    }

    @Test
    fun `at rest they are whole`() = settling(bars) { lift ->
        bars.scroll(400f)
        bars.scroll(-40f)
        lift()
        bars.gone shouldBe 1f
        bars.foot shouldBe 1f
        bars.scroll(-60f)
        lift()
        bars.gone shouldBe 0f
        bars.foot shouldBe 0f
    }

    @Test
    fun `at rest near the top they are there`() = settling(bars) { lift ->
        bars.scroll(90f)
        lift()
        bars.headerGone() shouldBe 0f
        bars.footGone() shouldBe 0f
    }

    @Test
    fun `they stay out of the way of what needs their place`() = settling(bars) { lift ->
        bars.scroll(20f)
        lift()
        bars.hide()
        lift()
        bars.gone shouldBe 1f
        bars.headerGone() shouldBe 20f
    }

    @Test
    fun `they come when they are to stay`() = settling(bars) { lift ->
        bars.scroll(400f)
        lift()
        bars.gone shouldBe 1f
        bars.stays = true
        lift()
        bars.gone shouldBe 0f
        bars.foot shouldBe 0f
    }

    @Test
    fun `a tab that isn't shown has them when it comes`() {
        val pages = listOf(HomeRoute, TopLevelRoute.Library)
        val home = HomeBars().apply { way = { 80 } }
        home.show(HomeRoute)
        home.of(HomeRoute).scroll(400f)
        home.between(pages, 0f, BarScroll::footGone) shouldBe 1f
        home.between(pages, 0.25f, BarScroll::footGone) shouldBe 0.75f
        home.show(TopLevelRoute.Library)
        home.between(pages, 0f, BarScroll::footGone) shouldBe 0f
    }
}
