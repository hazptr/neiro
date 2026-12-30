package neiro.track

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.IntSize
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import neiro.look.ListUnfolds
import org.junit.jupiter.api.Test

/** Where the popup under the cover ends up on a screen of 1000 with 100 of bars at its top and 200 at its foot. */
class TrackSlotTest {
    private val clock = BroadcastFrameClock()
    private var scrolled = 0f
    private val unfolds =
        ListUnfolds({ ScrollableState { delta -> delta.also { scrolled += it } } }) { null }

    private val root = mockk<LayoutCoordinates> {
        every { size } returns IntSize(1000, 1000)
        every { parentLayoutCoordinates } returns null
    }

    /** It begins at 500 and is [open] high. */
    private fun slot(open: Int) = TrackSlot(hasRow = true, foot = { 200f }, bar = { 100 }).also {
        it.open = open
        it.openAt = 20
        it.at = mockk {
            every { isAttached } returns true
            every { parentLayoutCoordinates } returns root
            every { localToRoot(any()) } answers { Offset(0f, 500f - scrolled) }
        }
    }

    private fun page(scope: CoroutineScope, isOpen: Boolean) =
        PageTracking(mockk(relaxed = true), mockk(), scope, MutableStateFlow(null)).also {
            if (isOpen) it.open(TrackPopup.Score, isUnasked = false)
        }

    private fun TestScope.raise(slot: TrackSlot, page: PageTracking) {
        backgroundScope.launch(clock) { slot.raise(page) { unfolds } }
        repeat(6) {
            runCurrent()
            clock.sendFrame(it * 16_000_000L)
        }
        runCurrent()
    }

    @Test
    fun `open when the page is made anew it is over the bar at the foot`() = runTest {
        val slot = slot(open = 400)
        val page = page(backgroundScope, isOpen = true)
        raise(slot, page)
        scrolled shouldBe 100f
        // The header came back into the page: where it is now is his
        scrolled = 0f
        raise(slot, page)
        scrolled shouldBe 0f
    }

    @Test
    fun `one that is too high for the screen begins right under the bar at its top`() = runTest {
        raise(slot(open = 900), page(backgroundScope, isOpen = true))
        scrolled shouldBe 420f
    }

    @Test
    fun `it is in sight as long as any of it is between the bars`() {
        val slot = slot(open = 300)
        slot.isSeen shouldBe true
        // It ends at 800, the bar at 100
        scrolled = 699f
        slot.isSeen shouldBe true
        scrolled = 700f
        slot.isSeen shouldBe false
        // On a phone on its side it may start under the foot
        scrolled = -280f
        slot.isSeen shouldBe false
    }

    @Test
    fun `it is out of sight once the header has left the list`() {
        val slot = slot(open = 300)
        slot.at = mockk { every { isAttached } returns false }
        slot.isSeen shouldBe false
    }

    @Test
    fun `without a popup the page stays`() = runTest {
        raise(slot(open = 400), page(backgroundScope, isOpen = false))
        scrolled shouldBe 0f
    }
}
