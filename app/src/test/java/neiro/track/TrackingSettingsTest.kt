package neiro.track

import eu.kanade.domain.track.model.AutoTrackState
import eu.kanade.tachiyomi.data.track.TrackerManager
import io.kotest.assertions.withClue
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import neiro.series.FakeSharedPreferences
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import tachiyomi.domain.manga.model.MangaTracker.AniList
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/** What the page of the trackers says of what he set, now and in earlier versions, and what a tap there changes. */
@OptIn(ExperimentalCoroutinesApi::class)
@Timeout(60)
class TrackingSettingsTest {

    private lateinit var world: TrackingWorld
    private lateinit var accounts: TrackerAccounts
    private lateinit var model: TrackingSettingsModel

    @AfterEach
    fun tearDown() {
        if (::world.isInitialized) world.close()
        Dispatchers.resetMain()
    }

    private fun test(stored: Map<String, Any> = emptyMap(), block: suspend TestScope.() -> Unit) = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        world = TrackingWorld(dispatcher, preferences = FakeSharedPreferences(HashMap(stored), tellsAtOnce = true))
        every { world.animePlanet.needsCheck } returns false
        val manager = mockk<TrackerManager> {
            val all = listOf(world.mal, world.aniList)
            every { trackers } returns all
            every { get(any<Long>()) } answers { all.find { it.id == firstArg<Long>() } }
        }
        accounts = TrackerAccounts(
            manager,
            world.trackPreferences,
            world.store,
            CoroutineScope(Dispatchers.Unconfined),
        )
        open()
        block()
    }

    private fun TestScope.open() {
        model = TrackingSettingsModel(
            world.logins,
            world.said,
            world.scan,
            accounts,
            world.trackPreferences,
            world.untracked,
            StandardTestDispatcher(testScheduler),
        )
    }

    private suspend fun TestScope.adds(): Boolean {
        world.has(world.manga(1, AniList to "5"))
        val page = SeriesTracking(1, backgroundScope, world.app, StandardTestDispatcher(testScheduler))
        page.start()
        runCurrent()
        val _ = world.work()
        page.close()
        return world.linked().isNotEmpty()
    }

    private fun TestScope.asks(): Boolean {
        world.byName = { listOf(world.entry(aniList = 5)) }
        world.has(world.manga(2))
        val page = SeriesTracking(2, backgroundScope, world.app, StandardTestDispatcher(testScheduler))
        page.start()
        advanceUntilIdle()
        return (page.state.value as? TrackState.Untracked)?.asks != null
    }

    // What is stored, as 0.21.3.50 and Next 24 wrote it

    private fun had(tracks: Boolean, asks: Boolean) = mapOf(
        "pref_neiro_track_library" to """{"2":$tracks}""",
        "pref_neiro_ask_to_track" to asks,
        "pref_neiro_match_mangabaka" to true,
    )

    @Test
    fun `it adds and asks what the page says, for each pair of answers he can have`() {
        for (tracks in listOf(true, false)) {
            for (asks in listOf(true, false)) {
                withClue("tracked $tracks, asked $asks") {
                    test(had(tracks, asks)) {
                        val state = model.state.value
                        state.isAsking.shouldBeFalse()
                        state.addsOn shouldBe if (tracks) setOf(2L) else emptySet()
                        state.asks shouldBe asks
                        adds() shouldBe tracks
                        asks() shouldBe (tracks && asks)
                        // Nothing of it is written anew
                        world.said.trackedOn() shouldBe if (tracks) setOf(2L) else emptySet()
                        world.said.asksToTrack.get() shouldBe asks
                    }
                    world.close()
                    test(had(tracks, asks)) {
                        world.loggedIn.value = emptyList()
                        open()
                        model.state.value.own.shouldBeEmpty()
                        model.state.value.addsOn.shouldBeEmpty()
                        adds().shouldBeFalse()
                        asks().shouldBeFalse()
                    }
                }
            }
        }
    }

    // A tap

    private val isOn = mapOf(
        "pref_neiro_match_mangabaka" to true,
        "pref_neiro_track_library" to """{"2":true,"1":false}""",
    )

    @Test
    fun `off is off everywhere, also where he is logged out`() = test(isOn) {
        world.loggedIn.value = listOf(world.mal)
        model.setAdds(false)
        world.said.trackedOn() shouldBe emptySet()
    }

    @Test
    fun `on takes all his trackers, and then those he ticks`() = test(had(tracks = false, asks = false)) {
        world.said.setLibrary(listOf(1), false)
        world.loggedIn.value = listOf(world.aniList, world.mal)
        open()
        model.setAdds(true)
        world.said.trackedOn() shouldBe setOf(1L, 2L)
        world.said.asksToTrack.get().shouldBeTrue()
        open()
        model.setAddsOn(setOf(1))
        world.said.trackedOn() shouldBe setOf(1L)
    }

    @Test
    fun `on again where he was never asked only asks from then on, on no tracker more`() = test(isOn) {
        world.said.asksToTrack.set(false)
        world.loggedIn.value = listOf(world.aniList, world.mal)
        open()
        model.setAdds(true)
        world.said.asksToTrack.get().shouldBeTrue()
        world.said.trackedOn() shouldBe setOf(2L)
    }

    @Test
    fun `what is sent is Mihon's two settings, each pair of them one answer`() = test {
        for (reads in listOf(true, false)) {
            AutoTrackState.entries.forEach { marks ->
                val sent = ProgressSent.of(reads, marks)
                model.setProgress(sent)
                world.trackPreferences.autoUpdateTrack.get() shouldBe reads
                world.trackPreferences.autoUpdateTrackOnMarkRead.get() shouldBe marks
            }
        }
        ProgressSent.offered.size shouldBe 4
    }

    // His trackers, and what there is to do

    @Test
    fun `one that is logged out comes first and keeps what he set for it`() = test(isOn) {
        world.loggedIn.value = listOf(world.aniList, world.mal)
        world.logins.waitFor(listOf(2))
        backgroundScope.collectState()
        runCurrent()
        model.state.value.own.map { it.name to it.isLost } shouldContainExactly
            listOf("AniList" to true, "MyAnimeList" to false)
        model.state.value.addsOn shouldBe setOf(2L)
    }

    @Test
    fun `his names are asked for once a day`() = test {
        listOf(world.aniList, world.mal).forEach { coEvery { it.refreshUser() } returns Unit }
        val now = Instant.fromEpochMilliseconds(1_800_000_000_000)
        accounts.refresh(now)
        accounts.refresh(now + 23.hours)
        coVerify(exactly = 1) { world.aniList.refreshUser() }
        accounts.refresh(now + 24.hours)
        coVerify(exactly = 2) { world.aniList.refreshUser() }
        coVerify(exactly = 0) { world.mal.refreshUser() }
    }

    private fun CoroutineScope.collectState() {
        val _ = launch { model.state.collect {} }
    }
}
