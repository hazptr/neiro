package neiro.track

import io.kotest.assertions.withClue
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import neiro.library.HiddenSeries
import neiro.library.SeriesKey
import neiro.series.SeriesSettings
import neiro.series.StoredSet
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.MangaTracker
import tachiyomi.domain.manga.model.MangaTracker.AniList
import tachiyomi.domain.manga.model.MangaTracker.MyAnimeList
import tachiyomi.source.local.LocalSource

/** What he is asked by itself on a series' page, about which trackers, and what comes of each answer. */
@OptIn(ExperimentalCoroutinesApi::class)
class AskToTrackTest {

    private lateinit var world: TrackingWorld
    private lateinit var page: SeriesTracking

    private val manga get() = world.series.value.getValue(1)

    @AfterEach
    fun tearDown() {
        if (::world.isInitialized) world.close()
    }

    /** He is on AniList and MyAnimeList, and has the library tracked on both. MangaBaka knows the series by its name. */
    private fun test(vararg ids: Pair<MangaTracker, String>, block: suspend TestScope.() -> Unit) = runTest {
        world = TrackingWorld(StandardTestDispatcher(testScheduler))
        world.loggedIn.value = listOf(world.aniList, world.mal)
        world.said.setMangaBaka(true)
        world.said.setLibrary(listOf(1, 2), true)
        world.byName = { listOf(world.entry(aniList = 5, mal = 6)) }
        world.has(world.manga(1, *ids))
        newPage()
        block()
    }

    private fun TestScope.newPage() {
        page = SeriesTracking(1, backgroundScope, world.app, StandardTestDispatcher(testScheduler), testTimeSource)
    }

    private fun TestScope.after(millis: Long): TrackPopup.Same? {
        advanceTimeBy(millis)
        runCurrent()
        return (page.state.value as? TrackState.Untracked)?.asks
    }

    private fun TestScope.open(): TrackPopup.Same? {
        page.start()
        return after(1)
    }

    private fun TestScope.openAgain(): TrackPopup.Same? {
        page.close()
        newPage()
        return open()
    }

    private suspend fun TestScope.work() {
        val _ = world.work()
        after(1)
    }

    private fun TestScope.isAsked(): Boolean = openAgain() != null

    private fun askedAbout(): Set<String> = world.settings.get(SeriesKey.of(manga), SeriesSettings.TRACKING_ASKED)
        ?.let(StoredSet::decode).orEmpty()

    // When

    private fun TestScope.openOn(): List<Long>? = open()?.trackerIds

    @Test
    fun `he is asked about one MangaBaka knows by its name, and nothing is tracked before he says so`() = test {
        openOn() shouldBe listOf(1L, 2L)
        work()
        world.linked().shouldBeEmpty()
        world.auto.pendingNow(1).shouldBeEmpty()
    }

    @Test
    fun `where the library isn't tracked nothing asks, with the switch from before still on`() = test {
        world.said.setLibrary(listOf(1, 2), false)
        world.said.asksToTrack.get().shouldBeTrue()
        open() shouldBe null
        work()
        world.linked().shouldBeEmpty()
        // Nor by its ids
        world.has(world.manga(1, AniList to "5", MyAnimeList to "6"))
        openAgain() shouldBe null
        work()
        world.linked().shouldBeEmpty()
        page.state.value.shouldBeInstanceOf<TrackState.Untracked>().isOneTap.shouldBeTrue()
    }

    @Test
    fun `he is asked only about the trackers the library is tracked on`() = test {
        world.said.setLibrary(listOf(1), false)
        openOn() shouldBe listOf(2L)
    }

    @Test
    fun `each thing that keeps it from asking`() = test {
        fun isAskedOnceBack(what: String, change: () -> Unit, back: () -> Unit) {
            change()
            withClue(what) { isAsked().shouldBeFalse() }
            back()
            withClue("after $what") { isAsked().shouldBeTrue() }
        }
        isAsked().shouldBeTrue()
        isAskedOnceBack("the switch", { world.said.asksToTrack.set(false) }, { world.said.asksToTrack.set(true) })
        isAskedOnceBack("incognito", { world.incognito.value = true }, { world.incognito.value = false })
        isAskedOnceBack(
            "a locked view",
            { HiddenSeries.publish(hidden = emptySet(), locked = setOf(1)) },
            { HiddenSeries.publish(emptySet(), emptySet()) },
        )
        val here = manga
        isAskedOnceBack("outside the library", { world.has(here.copy(favoriteAt = null)) }, { world.has(here) })
        isAskedOnceBack("Local", { world.has(here.copy(source = LocalSource.ID)) }, { world.has(here) })
        isAskedOnceBack(
            "off",
            { world.said.setLibrary(listOf(1, 2), false) },
            { world.said.setLibrary(listOf(1, 2), true) },
        )
    }

    @Test
    fun `it asks only while nobody does anything on the page`() {
        val touches = Touches()
        fun moment() = AskMoment(touches)
        moment().isNow(isAlone = true, scrolled = 0f).shouldBeTrue()

        for ((isAlone, scrolled) in listOf(false to 0f, true to 1f)) {
            val moment = moment()
            moment.isNow(isAlone, scrolled).shouldBeFalse()
            // It waits for the next opening
            moment.isNow(isAlone = true, scrolled = 0f).shouldBeFalse()
        }

        val moment = moment()
        touches.heard(isDown = true, isNew = true)
        touches.heard(isDown = false, isNew = false)
        moment.isNow(isAlone = true, scrolled = 0f).shouldBeFalse()
    }

    @Test
    fun `added on its page it may ask after the tap that added it`() {
        val touches = Touches()
        val moment = AskMoment(touches)
        moment.follow(null)
        moment.follow(TrackState.Nothing)
        touches.heard(isDown = true, isNew = true)
        touches.heard(isDown = false, isNew = false)
        moment.follow(TrackState.Untracked())
        moment.isNow(isAlone = true, scrolled = 0f).shouldBeTrue()
        touches.heard(isDown = true, isNew = true)
        touches.heard(isDown = false, isNew = false)
        moment.follow(TrackState.Untracked(listOf(1)))
        moment.isNow(isAlone = true, scrolled = 0f).shouldBeFalse()
    }

    // How often

    @Test
    fun `it counts for each tracker, so a new one asks once more`() = test {
        world.loggedIn.value = listOf(world.aniList)
        openOn() shouldBe listOf(2L)
        page.asked(listOf(2))
        // While it is open it stays
        after(1)?.trackerIds shouldBe listOf(2L)
        askedAbout() shouldBe setOf("2")
        openAgain() shouldBe null

        world.loggedIn.value = listOf(world.aniList, world.mal)
        openAgain()?.trackerIds shouldBe listOf(1L)
        page.asked(listOf(1))
        openAgain() shouldBe null
    }

    @Test
    fun `one that came by itself counts once it was seen or closed, one he opened at once`() = test {
        fun pageTracking() = PageTracking(page, mockk(), backgroundScope).also { it.start() }
        val first = pageTracking()
        first.open(after(1)!!, isUnasked = true)
        after(1)
        askedAbout().shouldBeEmpty()
        first.answered()
        after(1)
        askedAbout() shouldBe setOf("1", "2")
        first.shut()
        first.question shouldBe null

        // Another series, which nobody was asked about
        world.has(world.manga(1).copy(url = "/other"))
        askedAbout().shouldBeEmpty()
        newPage()
        val second = pageTracking()
        val same = after(1).shouldBeInstanceOf<TrackPopup.Same>()
        second.open(same, isUnasked = false)
        after(1)
        askedAbout() shouldBe setOf("1", "2")
    }

    @Test
    fun `what 0 21 3 48 asked by its name isn't asked again`() = test {
        world.settings.set(
            SeriesKey.of(manga),
            SeriesSettings.TRACKING_ASKED,
            StoredSet.encode(setOf("shown")),
        )
        open() shouldBe null
        page.state.value.shouldBeInstanceOf<TrackState.Untracked>().lookup.shouldBeInstanceOf<Lookup.One>()
    }

    // The answers

    @Test
    fun `Don't ask ends it for every series`() = test {
        open()
        page.askNoMore()
        after(1) shouldBe null
        world.said.asksToTrack.get().shouldBeFalse()
        isAsked().shouldBeFalse()
        // Those its source names still follow
        world.has(world.manga(1, AniList to "5", MyAnimeList to "6"))
        openAgain() shouldBe null
        work()
        world.linked() shouldBe mapOf(1L to 6L, 2L to 5L)
    }

    @Test
    fun `Track automatically is there while the library isn't tracked on all`() = test {
        page.canBeAutomatic.shouldBeFalse()
        world.said.setLibrary(listOf(1), false)
        page.canBeAutomatic.shouldBeTrue()
    }

    // By its name

    @Test
    fun `one tap tracks on what it showed`() = test {
        val same = open()!!
        same.trackerIds shouldBe listOf(1L, 2L)
        page.track(same.match, only = listOf(1))
        after(1)
        world.auto.pendingNow(1).map { it.trackerId } shouldBe listOf(1L)
    }

    @Test
    fun `a series he keeps private isn't asked about`() = test {
        world.wishes.keepPrivate(manga)
        open() shouldBe null
    }
}
