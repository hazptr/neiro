package neiro.track

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import tachiyomi.domain.manga.model.MangaTracker
import tachiyomi.domain.manga.model.MangaTracker.AniList
import tachiyomi.domain.manga.model.MangaTracker.MyAnimeList

/** A scan and the question on a series' page: neither asks for or tracks what the other has. */
@OptIn(ExperimentalCoroutinesApi::class)
@Timeout(60)
class AskAndScanTest {

    private lateinit var world: TrackingWorld
    private lateinit var page: SeriesTracking

    @AfterEach
    fun tearDown() {
        if (::world.isInitialized) world.close()
    }

    /** He is on AniList and MyAnimeList, and has the library tracked on those [ticked]. */
    private fun test(
        vararg ids: Pair<MangaTracker, String>,
        ticked: List<Long> = emptyList(),
        block: suspend TestScope.() -> Unit,
    ) = runTest {
        world = TrackingWorld(StandardTestDispatcher(testScheduler))
        runCurrent()
        world.loggedIn.value = listOf(world.aniList, world.mal)
        world.said.setMangaBaka(true)
        world.said.setLibrary(listOf(1L, 2L) - ticked.toSet(), false)
        if (ticked.isNotEmpty()) world.said.setLibrary(ticked, true)
        world.has(world.manga(1, *ids))
        block()
    }

    private fun TestScope.open(): TrackPopup.Question? {
        page = SeriesTracking(1, backgroundScope, world.app, StandardTestDispatcher(testScheduler), testTimeSource)
        page.start()
        runCurrent()
        return page.state.value?.asks
    }

    private suspend fun TestScope.scanAll() {
        world.scan.start()
        runCurrent()
        world.scanned() shouldBe AutoTracking.Outcome.DONE
    }

    private suspend fun TestScope.work() {
        runCurrent()
        val _ = world.work()
        runCurrent()
    }

    private suspend fun results(): ScanResults = world.scan.results.first()

    private suspend fun reason(): NotTracked? = results().notTracked.singleOrNull()?.reason

    private val both = arrayOf(AniList to "5", MyAnimeList to "6")

    // Skipped

    @Test
    fun `what he skipped stays out of each scan, also once all is ticked, and says so`() = test(*both) {
        open()
        page.skip(TrackPopup.Named(listOf(1, 2)))
        runCurrent()
        world.said.setLibrary(listOf(1, 2), true)
        repeat(2) {
            scanAll()
            reason() shouldBe NotTracked.SKIPPED
            // It is nothing the scan went through
            world.scan.state.first() shouldBe ScanState.Over(0, 0, 0)
        }
        world.tries.shouldBeEmpty()

        // One he logs in to later is another matter
        world.loggedIn.value += world.shikimori
        world.has(world.manga(1, *both, MangaTracker.Shikimori to "8"))
        scanAll()
        results().ready.single().trackerIds shouldContainExactly listOf(4L)
        world.linked().shouldBeEmpty()
    }

    @Test
    fun `one tracker skipped of what its source names is skipped, whatever else he is on`() = test(AniList to "5") {
        world.said.setMangaBaka(false)
        open() shouldBe TrackPopup.Named(listOf(2))
        page.skip(TrackPopup.Named(listOf(2)))
        runCurrent()
        world.said.setLibrary(listOf(1, 2), true)
        scanAll()
        reason() shouldBe NotTracked.SKIPPED
    }

    @Test
    fun `skipped, a removed one stays told apart from it`() = test(*both) {
        open()
        page.track(TrackPopup.Named(listOf(1, 2)))
        work()
        page.undo()
        runCurrent()
        scanAll()
        reason() shouldBe NotTracked.REMOVED
    }

    @Test
    fun `skipped after the scan it is no longer ready`() = test(*both) {
        scanAll()
        results().ready.single().trackerIds shouldContainExactly listOf(1L, 2L)
        open()
        page.skip(TrackPopup.Named(listOf(1, 2)))
        runCurrent()
        results().ready.shouldBeEmpty()
        reason() shouldBe NotTracked.SKIPPED
    }

    @Test
    fun `skipped while the scan has it, the scan leaves it alone`() = test(AniList to "5") {
        val isAsked = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()
        world.byId = { _, _ ->
            isAsked.complete(Unit)
            answer.await()
            listOf(world.entry(aniList = 5, mal = 6))
        }
        world.scan.start()
        runCurrent()
        val scan = async { world.scanned() }
        isAsked.await()
        open().shouldBeInstanceOf<TrackPopup.Named>()
        page.skip(TrackPopup.Named(listOf(2), looking = listOf(1)))
        runCurrent()
        answer.complete(Unit)
        scan.await() shouldBe AutoTracking.Outcome.DONE
        results().ready.shouldBeEmpty()
        reason() shouldBe NotTracked.SKIPPED
    }

    @Test
    fun `closed without an answer it isn't skipped, and a later yes takes it along`() = test(*both) {
        val asks = open()!!
        page.asked(asks.all)
        runCurrent()
        world.said.setLibrary(listOf(1, 2), true)
        scanAll()
        world.linked() shouldBe mapOf(1L to 6L, 2L to 5L)
        open() shouldBe null
    }

    // Both at once

    @Test
    fun `tracked from the popup while the scan has it, it goes on each list once`() =
        test(AniList to "5", ticked = listOf(1)) {
            val isAsked = CompletableDeferred<Unit>()
            val answer = CompletableDeferred<Unit>()
            world.byId = { _, _ ->
                isAsked.complete(Unit)
                answer.await()
                listOf(world.entry(aniList = 5, mal = 6))
            }
            world.scan.start()
            runCurrent()
            val scan = async { world.scanned() }
            isAsked.await()
            // The scan has the ticked one, the popup asks for the other
            val asks = open().shouldBeInstanceOf<TrackPopup.Named>()
            asks shouldBe TrackPopup.Named(listOf(2))
            page.track(asks)
            runCurrent()
            answer.complete(Unit)
            scan.await()
            // It isn't ready to be put where he just had it put
            results().ready.shouldBeEmpty()
            work()
            world.linked() shouldBe mapOf(1L to 6L, 2L to 5L)
            world.tries.sorted() shouldContainExactly listOf(1L, 2L)
            open() shouldBe null
        }

    @Test
    fun `what he picked and isn't linked yet is left to that, not followed by the scan`() =
        test(AniList to "5", ticked = listOf(1, 2)) {
            open()
            page.track(Match.of(world.entry(aniList = 7)), only = listOf(2))
            runCurrent()
            scanAll()
            world.tries.shouldBeEmpty()
            work()
            world.linked() shouldBe mapOf(2L to 7L)
            results().run { notTracked + ready + toCheck }.shouldBeEmpty()
        }

    // By title

    @Test
    fun `a title match he answers on the page is no more to check`() = test {
        world.bySource = { emptyMap() }
        world.byName = { listOf(world.entry(aniList = 5, mal = 6)) }
        scanAll()
        results().toCheck.single().series.id shouldBe 1L
        world.linked().shouldBeEmpty()
        val asks = open().shouldBeInstanceOf<TrackPopup.Same>()
        // Looked up once for both
        world.asked shouldContainExactly listOf("Harbour")
        page.track(asks.match, only = asks.trackerIds)
        work()
        results().toCheck.shouldBeEmpty()
        world.linked() shouldBe mapOf(1L to 6L, 2L to 5L)

        // Taken back, it isn't asked about in either place
        page.undo()
        runCurrent()
        results().toCheck.shouldBeEmpty()
        reason() shouldBe NotTracked.REMOVED
        open() shouldBe null
    }

    @Test
    fun `none of these on the page settles the match, also before the scan got to it`() = test {
        world.bySource = { emptyMap() }
        world.byName = { listOf(world.entry(aniList = 5)) }
        scanAll()
        open().shouldBeInstanceOf<TrackPopup.Same>()
        page.noneOfThese()
        runCurrent()
        results().toCheck.shouldBeEmpty()
        reason() shouldBe NotTracked.NO_MATCH
        scanAll()
        reason() shouldBe NotTracked.NO_MATCH
        open() shouldBe null
    }

    // The settings

    @Test
    fun `Ask to track changes nothing for a scan, which tracks where he ticked`() = test(*both, ticked = listOf(2)) {
        world.said.asksToTrack.set(false)
        scanAll()
        world.linked() shouldBe mapOf(2L to 5L)
        results().ready.single().trackerIds shouldContainExactly listOf(1L)
        open() shouldBe null
        world.said.asksToTrack.set(true)
        scanAll()
        world.linked() shouldBe mapOf(2L to 5L)
        open() shouldBe TrackPopup.Named(listOf(1))
    }
}
