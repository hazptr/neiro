package neiro.track

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import neiro.story.StoryTrack
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.Manga

/** When the tray of a series' page opens, and that it doesn't when it would be in the way. */
@OptIn(ExperimentalCoroutinesApi::class)
class PageTrackingTest {

    private val added = MutableSharedFlow<Long>()
    private val auto = mockk<AutoTracking> { every { added } returns this@PageTrackingTest.added }
    private val found = mockk<Found>()
    private var comesUp = true
    private val ask = mockk<AskTracking> {
        coEvery { known(1) } returns null
        coEvery { find(1) } returns found
        coEvery { isOffered(1) } returns true
        coEvery { isTrackable(1) } returns true
        coEvery { comesUp(1, any()) } answers { comesUp }
        coEvery { offer(1, any(), any()) } answers { AskOffer(Manga.create(), null, secondArg(), thirdArg()) }
    }
    private val page = PageTracking(1, auto, ask)
    private var openedAt = -1L

    private fun TestScope.show(): suspend () -> Unit = {
        openedAt = currentTime
        page.jump()
    }

    @Test
    fun `what is known opens soon after the page, else it is looked for a little later`() = runTest {
        page.opened({ true }, show())
        openedAt shouldBe 1000
        page.tray?.by shouldBe AskedBy.OPENING

        coEvery { ask.known(1) } returns found
        val other = PageTracking(1, auto, ask)
        other.load()
        val began = currentTime
        other.opened({ true }) { openedAt = currentTime - began }
        openedAt shouldBe 450
    }

    @Test
    fun `it waits for a finger or a sheet, and opens once, when it is time`() = runTest {
        var isFree = false
        val opening = launch { page.opened({ isFree }, show()) }
        advanceTimeBy(5000)
        page.isOpen shouldBe false
        // A row that came late would push the page
        page.offer.shouldBeNull()
        isFree = true
        opening.join()
        page.isOpen shouldBe true
        page.close()
        page.opened({ true }, show())
        page.isOpen shouldBe false

        comesUp = false
        val other = PageTracking(1, auto, ask)
        other.opened({ true }, show())
        other.isOpen shouldBe false
    }

    @Test
    fun `leaving while it looks opens nothing, and the page asks when it is back`() = runTest {
        coEvery { ask.find(1) } coAnswers { awaitCancellation() }
        val looking = launch { page.opened({ true }, show()) }
        advanceTimeBy(5000)
        looking.cancel()
        runCurrent()
        page.isOpen shouldBe false
        coEvery { ask.find(1) } returns found
        page.opened({ true }, show())
        page.isOpen shouldBe true
    }

    @Test
    fun `one that nothing was found for is looked for again when its source names it`() = runTest {
        coEvery { ask.find(1) } returns null
        page.opened({ true }, show())
        page.isOpen shouldBe false
        coEvery { ask.find(1) } returns found
        page.opened({ true }, show())
        page.isOpen shouldBe true
    }

    @Test
    fun `adding asks whether or not it was asked before, about this series only`() = runTest {
        comesUp = false
        val following = launch { page.followAdded({ true }, show()) }
        runCurrent()
        added.emit(2)
        runCurrent()
        page.isOpen shouldBe false
        added.emit(1)
        runCurrent()
        page.isOpen shouldBe true
        page.tray?.by shouldBe AskedBy.ADDING
        page.close()
        comesUp = true
        page.opened({ true }, show())
        page.isOpen shouldBe false
        following.cancel()
    }

    @Test
    fun `left alone it goes into the row, which opens it by hand`() = runTest {
        page.opened({ true }, show())
        page.close()
        page.offer?.by shouldBe AskedBy.OPENING
    }

    @Test
    fun `skipping and an offer that is over leave nothing`() = runTest {
        every { ask.skip(any()) } answers {}
        page.opened({ true }, show())
        page.skip()
        page.offer.shouldBeNull()
        page.isOpen shouldBe false

        coEvery { ask.known(1) } returns found
        page.load()
        coEvery { ask.isOffered(1) } returns false
        page.check()
        page.offer.shouldBeNull()
        coVerify(exactly = 1) { ask.skip(any()) }
    }

    @Test
    fun `without an offer the row leads to the search, until the series is tracked or skipped`() = runTest {
        page.isTrackable shouldBe false
        page.load()
        page.isTrackable shouldBe true
        page.search()
        page.search?.trackerId.shouldBeNull()
        page.endSearch()
        page.search.shouldBeNull()

        page.answered()
        page.isTrackable shouldBe false
        page.check()
        page.isTrackable shouldBe true
        coEvery { ask.isTrackable(1) } returns false
        page.check()
        page.isTrackable shouldBe false
    }

    @Test
    fun `the row says where the series is furthest`() {
        fun track(
            id: Long,
            place: Double?,
            score: String? = null,
        ) = StoryTrack(id, site = null, status = null, place, score)
        furthest(listOf(track(1, 8.0), track(2, 12.0), track(3, 12.0, "7")), mine = 0.0)?.trackerId shouldBe 3
        furthest(listOf(track(1, 8.0), track(2, 8.0)), mine = 0.0)?.trackerId shouldBe 1
        // One that is still being linked has the place of the app
        furthest(listOf(track(1, 8.0), track(2, null)), mine = 9.0)?.trackerId shouldBe 2
        furthest(emptyList(), mine = 9.0).shouldBeNull()
    }
}
