package neiro.track

import io.kotest.assertions.withClue
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import neiro.library.HiddenSeries
import neiro.library.SeriesKey
import neiro.series.SeriesSettings
import neiro.series.SeriesSettingsImport
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.MangaTracker
import tachiyomi.domain.manga.model.MangaTracker.AniList
import tachiyomi.domain.manga.model.MangaTracker.Kitsu
import tachiyomi.domain.manga.model.MangaTracker.MyAnimeList
import tachiyomi.source.local.LocalSource
import java.io.IOException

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

    /** He is on AniList and MyAnimeList, and tracks the library on neither. */
    private fun test(vararg ids: Pair<MangaTracker, String>, block: suspend TestScope.() -> Unit) = runTest {
        world = TrackingWorld(StandardTestDispatcher(testScheduler))
        world.loggedIn.value = listOf(world.aniList, world.mal)
        world.said.setMangaBaka(true)
        world.said.setLibrary(listOf(1, 2), false)
        world.has(world.manga(1, *ids))
        newPage()
        block()
    }

    private fun TestScope.newPage() {
        page = SeriesTracking(1, backgroundScope, world.app, StandardTestDispatcher(testScheduler), testTimeSource)
    }

    private fun TestScope.after(millis: Long): TrackPopup.Question? {
        advanceTimeBy(millis)
        runCurrent()
        return page.state.value?.asks
    }

    private fun TestScope.open(): TrackPopup.Question? {
        page.start()
        return after(1)
    }

    private fun TestScope.openAgain(): TrackPopup.Question? {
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
        ?.let(SeriesSettingsImport::decodeSet).orEmpty()

    private val both = arrayOf(AniList to "5", MyAnimeList to "6")

    // When

    @Test
    fun `its ids are asked about at once, and nothing is tracked before he says so`() = test(*both) {
        open() shouldBe TrackPopup.Named(listOf(1, 2))
        world.asked.shouldBeEmpty()
        work()
        world.linked().shouldBeEmpty()
        world.auto.pendingNow(1).shouldBeEmpty()
    }

    @Test
    fun `each thing that keeps it from asking`() = test(*both) {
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
        isAskedOnceBack("no ids", { world.has(here.copy(trackers = emptyMap())) }, { world.has(here) })
        isAskedOnceBack(
            "logged out",
            { world.loggedIn.value = emptyList() },
            { world.loggedIn.value = listOf(world.aniList, world.mal) },
        )
        // Those just follow
        world.said.setLibrary(listOf(1, 2), true)
        isAsked().shouldBeFalse()
    }

    @Test
    fun `a tracker without an answer isn't asked about, and a ticked one just follows`() = test(*both) {
        world.loggedIn.value = listOf(world.aniList, world.mal, world.shikimori)
        world.has(world.manga(1, *both, MangaTracker.Shikimori to "8"))
        world.said.setLibrary(listOf(2), true)
        open() shouldBe TrackPopup.Named(listOf(1))
        work()
        world.linked() shouldBe mapOf(2L to 5L)
        page.state.value.shouldBeInstanceOf<TrackState.Tracked>().asks shouldBe TrackPopup.Named(listOf(1))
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
    fun `it counts for each tracker, so a new one asks once more`() = test(*both) {
        world.loggedIn.value = listOf(world.aniList)
        open() shouldBe TrackPopup.Named(listOf(2))
        page.asked(listOf(2))
        // While it is open it stays
        after(1) shouldBe TrackPopup.Named(listOf(2))
        askedAbout() shouldBe setOf("2")
        openAgain() shouldBe null

        world.loggedIn.value = listOf(world.aniList, world.mal)
        openAgain() shouldBe TrackPopup.Named(listOf(1))
        page.asked(listOf(1))
        openAgain() shouldBe null
    }

    @Test
    fun `one that came by itself counts once it was seen or closed, one he opened at once`() = test(*both) {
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

        world.has(world.manga(1).copy(url = "/other"))
        world.byName = { listOf(world.entry(aniList = 7)) }
        newPage()
        val second = pageTracking()
        val same = after(1).shouldBeInstanceOf<TrackPopup.Same>()
        second.open(same, isUnasked = false)
        after(1)
        askedAbout() shouldBe setOf("2")
    }

    @Test
    fun `what 0 21 3 48 asked by its name isn't asked by it again, only by its ids`() = test {
        world.settings.set(
            SeriesKey.of(manga),
            SeriesSettings.TRACKING_ASKED,
            SeriesSettingsImport.encodeSet(setOf("shown")),
        )
        world.byName = { listOf(world.entry(aniList = 5)) }
        open() shouldBe null
        page.state.value.shouldBeInstanceOf<TrackState.Untracked>().lookup.shouldBeInstanceOf<Lookup.One>()
        world.has(manga.copy(trackers = mapOf(AniList to "5")))
        openAgain().shouldBeInstanceOf<TrackPopup.Named>().trackerIds shouldBe listOf(2L)
    }

    // The answers

    @Test
    fun `Track puts it on all of them`() = test(*both) {
        page.track(open() as TrackPopup.Named)
        after(1) shouldBe null
        work()
        world.linked() shouldBe mapOf(1L to 6L, 2L to 5L)
        world.links.value.none { it.private }.shouldBeTrue()
        // The source's own entries aren't MangaBaka's
        world.matched.among(manga, world.links.value).shouldBeEmpty()
        page.state.value.shouldBeInstanceOf<TrackState.Tracked>().canUndo.shouldBeTrue()
        page.undo()
        after(1)
        world.linked().shouldBeEmpty()
        isAsked().shouldBeFalse()
    }

    @Test
    fun `held, it is private where that is possible and left out elsewhere`() = test(*both) {
        page.track(open() as TrackPopup.Named, isPrivate = true)
        after(1)
        work()
        world.links.value.associate { it.trackerId to it.private } shouldBe mapOf(2L to true)
        isAsked().shouldBeFalse()
    }

    @Test
    fun `Skip keeps it off all of them, also once the library is tracked`() = test(*both) {
        page.skip(open() as TrackPopup.Named)
        after(1) shouldBe null
        page.state.value.shouldBeInstanceOf<TrackState.Untracked>()
        isAsked().shouldBeFalse()
        world.said.setLibrary(listOf(1, 2), true)
        openAgain()
        work()
        world.linked().shouldBeEmpty()

        // Track in the row still does
        page.track()
        after(1)
        work()
        world.linked() shouldBe mapOf(1L to 6L, 2L to 5L)
    }

    @Test
    fun `closed it was asked, not skipped`() = test(*both) {
        val question = open()!!
        page.asked(question.all)
        isAsked().shouldBeFalse()
        world.said.setLibrary(listOf(1, 2), true)
        openAgain()
        work()
        world.linked() shouldBe mapOf(1L to 6L, 2L to 5L)
    }

    @Test
    fun `Don't ask ends it for every series`() = test(*both) {
        open()
        page.askNoMore()
        after(1) shouldBe null
        world.said.asksToTrack.get().shouldBeFalse()
        isAsked().shouldBeFalse()
        // Only by itself: the row is as it was
        page.track()
        after(1)
        work()
        world.linked() shouldBe mapOf(1L to 6L, 2L to 5L)
    }

    @Test
    fun `Track automatically is there while the library isn't tracked on all`() = test(*both) {
        page.canBeAutomatic.shouldBeTrue()
        world.said.setLibrary(listOf(1, 2), true)
        page.canBeAutomatic.shouldBeFalse()
    }

    // Those MangaBaka is asked for

    @Test
    fun `the others are looked for once, dimmed until then`() = test(AniList to "5") {
        world.byId = { _, _ ->
            delay(2000)
            listOf(world.entry(aniList = 5, mal = 6))
        }
        open() shouldBe TrackPopup.Named(listOf(2), looking = listOf(1))
        after(2000) shouldBe TrackPopup.Named(listOf(1, 2))
        page.asked(listOf(1, 2))
        isAsked().shouldBeFalse()
        world.asked shouldHaveSize 1
    }

    @Test
    fun `one it doesn't have goes, and isn't counted`() = test(AniList to "5") {
        world.byId = { _, _ ->
            delay(2000)
            listOf(world.entry(aniList = 5))
        }
        open() shouldBe TrackPopup.Named(listOf(2), looking = listOf(1))
        page.asked(listOf(2))
        after(2000) shouldBe TrackPopup.Named(listOf(2))
        askedAbout() shouldBe setOf("2")
    }

    @Test
    fun `without an answer, a connection or MangaBaka there are only the others`() = test(AniList to "5") {
        world.byId = { _, _ -> throw IOException() }
        open() shouldBe TrackPopup.Named(listOf(2))
        world.byId = { _, _ ->
            delay(60_000)
            emptyList()
        }
        openAgain() shouldBe TrackPopup.Named(listOf(2), looking = listOf(1))
        after(20_000) shouldBe TrackPopup.Named(listOf(2))
        world.asked.clear()
        world.isOnline = false
        openAgain() shouldBe TrackPopup.Named(listOf(2))
        world.isOnline = true
        world.said.setMangaBaka(false)
        openAgain() shouldBe TrackPopup.Named(listOf(2))
        world.asked.shouldBeEmpty()
    }

    @Test
    fun `with only others' ids it asks once MangaBaka knows it on his`() = test(Kitsu to "3") {
        world.byId = { _, _ ->
            delay(2000)
            listOf(world.entry(aniList = 5))
        }
        open() shouldBe null
        after(2000) shouldBe TrackPopup.Named(listOf(2))
        page.track(TrackPopup.Named(listOf(2)))
        after(1)
        work()
        world.linked() shouldBe mapOf(2L to 5L)
        world.matched.among(manga, world.links.value) shouldBe setOf(2L)
    }

    @Test
    fun `Track before the answer takes those too once it is there`() = test(AniList to "5") {
        world.byId = { _, _ ->
            delay(2000)
            listOf(world.entry(aniList = 5, mal = 6))
        }
        page.track(open() as TrackPopup.Named)
        after(1)
        askedAbout() shouldBe setOf("2")
        work()
        world.linked() shouldBe mapOf(2L to 5L)
        // Also when the page is left
        page.close()
        after(2000)
        work()
        world.linked() shouldBe mapOf(1L to 6L, 2L to 5L)
        askedAbout() shouldContainExactlyInAnyOrder setOf("1", "2")
    }

    @Test
    fun `taken back before the answer nothing follows`() = test(AniList to "5") {
        world.byId = { _, _ ->
            delay(2000)
            listOf(world.entry(aniList = 5, mal = 6))
        }
        page.track(open() as TrackPopup.Named)
        after(1)
        page.undo()
        after(3000)
        work()
        world.linked().shouldBeEmpty()
    }

    @Test
    fun `Track without an answer leaves the others for another time`() = test(AniList to "5") {
        world.byId = { _, _ ->
            delay(2000)
            throw IOException()
        }
        page.track(open() as TrackPopup.Named)
        after(3000)
        askedAbout() shouldBe setOf("2")
        world.byId = { _, _ -> listOf(world.entry(aniList = 5, mal = 6)) }
        openAgain() shouldBe TrackPopup.Named(listOf(1))
    }

    // By its name

    @Test
    fun `by its name it asks for ticked trackers too, and one tap tracks on what it showed`() = test {
        world.said.setLibrary(listOf(2), true)
        world.byName = { listOf(world.entry(aniList = 5, mal = 6)) }
        val same = open().shouldBeInstanceOf<TrackPopup.Same>()
        same.trackerIds shouldBe listOf(1L, 2L)
        page.track(same.match, only = listOf(1))
        after(1)
        world.auto.pendingNow(1).map { it.trackerId } shouldBe listOf(1L)
    }

    @Test
    fun `by its name a series he keeps private isn't asked about`() = test {
        world.byName = { listOf(world.entry(aniList = 5)) }
        world.finder.keepPrivate(manga)
        open() shouldBe null
    }
}
