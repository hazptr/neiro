package neiro.track

import dev.icerock.moko.resources.StringResource
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import neiro.details.Edit
import neiro.details.SeriesEdits
import neiro.details.edited
import neiro.library.HiddenSeries
import neiro.story.StoryTrack
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaTracker
import tachiyomi.domain.manga.model.MangaTracker.AniList
import tachiyomi.domain.manga.model.MangaTracker.Kitsu
import tachiyomi.domain.manga.model.MangaTracker.MangaBaka
import tachiyomi.domain.manga.model.MangaTracker.MyAnimeList
import tachiyomi.domain.manga.model.MangaTracker.Shikimori
import tachiyomi.i18n.MR
import tachiyomi.source.local.LocalSource
import java.io.IOException
import java.net.UnknownHostException
import eu.kanade.tachiyomi.data.database.models.Track as DbTrack

/** What the page of a series shows, when, and what comes of the taps on it. */
@OptIn(ExperimentalCoroutinesApi::class)
class SeriesTrackingTest {

    private lateinit var world: TrackingWorld
    private lateinit var page: SeriesTracking

    @AfterEach
    fun tearDown() {
        if (::world.isInitialized) world.close()
    }

    private fun test(vararg ids: Pair<MangaTracker, String>, block: suspend TestScope.() -> Unit) = runTest {
        world = TrackingWorld(StandardTestDispatcher(testScheduler))
        world.said.setMangaBaka(true)
        world.has(world.manga(1, *ids))
        newPage()
        block()
    }

    private fun TestScope.newPage() {
        page = SeriesTracking(1, backgroundScope, world.app, StandardTestDispatcher(testScheduler), testTimeSource)
    }

    private fun TestScope.after(millis: Long): TrackState? {
        advanceTimeBy(millis)
        runCurrent()
        return page.state.value
    }

    private fun TestScope.open(): TrackState? {
        page.start()
        return after(1)
    }

    private fun lookup() = (page.state.value as TrackState.Untracked).lookup

    private fun asks() = (page.state.value as? TrackState.Untracked)?.asks

    private fun adding() = (page.state.value as TrackState.Tracked).adding

    private suspend fun TestScope.work(): TrackState? {
        val _ = world.work()
        return after(1)
    }

    private fun change(to: Manga.() -> Manga) = world.has(world.series.value.getValue(1).to())

    // By its name

    @Test
    fun `nothing happens before the page is drawn`() = test {
        world.byName = { listOf(world.entry(aniList = 5)) }
        after(60_000) shouldBe null
        world.asked.shouldBeEmpty()
        open()
        world.asked shouldBe listOf("Harbour")
    }

    @Test
    fun `one match opens the popup by itself, once, and tracks it on a tap`() = test {
        world.said.setLibrary(listOf(2), true)
        world.byName =
            { listOf(world.entry(aniList = 5, mal = 6), world.entry(aniList = 7, called = "Harbour lights")) }
        open()
        val one = lookup().shouldBeInstanceOf<Lookup.One>()
        one.trackerIds shouldBe listOf(2L)
        asks() shouldBe TrackPopup.Same(one.match, listOf(2))
        page.asked(listOf(2))
        after(1)
        page.close()

        // Known the next time, and it isn't opened again
        newPage()
        open()
        lookup() shouldBe one
        asks() shouldBe null
        world.asked shouldHaveSize 1

        page.track(one.match)
        after(1).shouldBeInstanceOf<TrackState.Tracked>().canUndo.shouldBeTrue()
        world.linked().shouldBeEmpty()
        work().shouldBeInstanceOf<TrackState.Tracked>().on.map { it.trackerId } shouldBe listOf(2L)
        world.linked() shouldBe mapOf(2L to 5L)
        world.proofs.among(world.series.value.getValue(1), world.links.value) shouldBe setOf(2L)
    }

    @Test
    fun `searching shows after half a second and stands long enough to be read`() = test {
        world.byName = {
            delay(550)
            listOf(world.entry(aniList = 5))
        }
        open()
        after(498)
        lookup() shouldBe Lookup.None
        after(2)
        lookup() shouldBe Lookup.Searching
        after(590)
        lookup() shouldBe Lookup.Searching
        after(20)
        lookup().shouldBeInstanceOf<Lookup.One>()
    }

    @Test
    fun `a quick answer never says searching`() = test {
        world.byName = {
            delay(450)
            emptyList()
        }
        open()
        repeat(60) {
            after(10)
            (lookup() == Lookup.Searching).shouldBeFalse()
        }
        lookup() shouldBe Lookup.NoMatch
    }

    @Test
    fun `leaving doesn't end the lookup`() = test {
        val answer = CompletableDeferred<Unit>()
        world.byName = {
            answer.await()
            listOf(world.entry(aniList = 5))
        }
        open()
        page.close()
        after(3000)
        answer.complete(Unit)
        after(1)
        newPage()
        open()
        lookup().shouldBeInstanceOf<Lookup.One>()
        world.asked shouldHaveSize 1
    }

    @Test
    fun `several, none on the user's trackers, and no answer`() = test {
        world.byName = { listOf(world.entry(aniList = 5), world.entry(aniList = 7, id = 8)) }
        open()
        lookup() shouldBe Lookup.Several(2)
        page.close()

        change { copy(title = "Minato") }
        world.byName = { listOf(world.entry(mal = 6, called = "Minato")) }
        newPage()
        open()
        lookup() shouldBe Lookup.NoMatch
        page.close()

        change { copy(title = "Quay") }
        world.byName = { throw IOException() }
        newPage()
        open()
        lookup() shouldBe Lookup.None
        page.close()

        // That isn't kept
        world.byName = { listOf(world.entry(aniList = 5, called = "Quay")) }
        newPage()
        open()
        lookup().shouldBeInstanceOf<Lookup.One>()
    }

    @Test
    fun `what the list finds under its name after there was no answer stands in the row too`() = test {
        world.byName = { throw IOException() }
        open()
        lookup() shouldBe Lookup.None
        val list = page.list(backgroundScope)
        after(1)
        list.state.value!!.results.shouldBeInstanceOf<MatchList.Results.NoAnswer>()
        lookup() shouldBe Lookup.None

        world.byName = { listOf(world.entry(aniList = 5), world.entry(aniList = 7, id = 8)) }
        list.search("Pier")
        after(1)
        lookup() shouldBe Lookup.None
        list.search("Harbour")
        after(1)
        lookup() shouldBe Lookup.Several(2)
        page.close()
        newPage()
        open()
        lookup() shouldBe Lookup.Several(2)
    }

    @Test
    fun `what he looks for in incognito isn't kept`() = test {
        world.incognito.value = true
        world.byName = { listOf(world.entry(aniList = 5)) }
        page.list(backgroundScope)
        after(1)
        world.asked shouldBe listOf("Harbour")
        world.app.identity.knownByName(world.series.value.getValue(1)) shouldBe null
    }

    @Test
    fun `only matches the list has are counted, and one of several isn't asked about by itself`() = test {
        world.said.setLibrary(listOf(2), false)
        val elsewhere = world.entry(mal = 6, id = 7)
        world.byName = { listOf(elsewhere, world.entry(aniList = 5), world.entry(aniList = 7, id = 8)) }
        open()
        lookup() shouldBe Lookup.Several(2)
        page.close()

        change { copy(title = "Minato") }
        world.byName = {
            listOf(world.entry(mal = 6, id = 7, called = "Minato"), world.entry(aniList = 5, called = "Minato"))
        }
        newPage()
        open()
        val one = lookup().shouldBeInstanceOf<Lookup.One>()
        one.trackerIds shouldBe listOf(2L)
        asks() shouldBe null
    }

    @Test
    fun `taken off again its match stands in the row, and the popup stays shut`() = test {
        world.said.setLibrary(listOf(2), false)
        world.byName = { listOf(world.entry(aniList = 5)) }
        world.links.value = listOf(world.link(1, 2, 5))
        open().shouldBeInstanceOf<TrackState.Tracked>()
        page.stop(isOffLists = false) {}
        after(1)
        lookup().shouldBeInstanceOf<Lookup.One>()
        asks() shouldBe null
        page.close()
        newPage()
        open()
        val one = lookup().shouldBeInstanceOf<Lookup.One>()
        asks() shouldBe null
        world.asked shouldHaveSize 1
        world.isWorkWaiting.shouldBeFalse()

        page.track(one.match)
        after(1)
        work()
        world.linked() shouldBe mapOf(2L to 5L)
        // Off the last tracker in its sheet: the link goes before that is noted
        world.links.value = emptyList()
        after(1)
        world.auto.onUnlinked(1, 2)
        after(1)
        lookup() shouldBe one
    }

    @Test
    fun `taken off one of his trackers only, the popup asks about the others`() = test {
        world.said.setLibrary(listOf(1, 2), true)
        world.loggedIn.value = listOf(world.aniList, world.mal)
        world.wishes.leaveOut(world.series.value.getValue(1), setOf(1))
        world.byName = { listOf(world.entry(aniList = 5, mal = 6)) }
        open()
        asks().shouldBeInstanceOf<TrackPopup.Same>().trackerIds shouldBe listOf(2L)
    }

    @Test
    fun `none of these ends the asking`() = test {
        world.byName = { listOf(world.entry(aniList = 5)) }
        open()
        page.noneOfThese()
        after(1) shouldBe TrackState.Untracked()
    }

    @Test
    fun `in incognito, for a locked view, Local, without MangaBaka or a connection there is only Track`() = test {
        val plain = TrackState.Untracked()
        world.incognito.value = true
        open() shouldBe plain
        world.incognito.value = false
        HiddenSeries.publish(hidden = emptySet(), locked = setOf(1))
        after(1)
        page.close()
        newPage()
        world.asked.clear()
        open() shouldBe plain
        HiddenSeries.publish(emptySet(), emptySet())
        world.said.setMangaBaka(false)
        after(1) shouldBe plain
        change { copy(source = LocalSource.ID) }
        world.said.setMangaBaka(true)
        after(1) shouldBe plain
        world.isOnline = false
        change { copy(source = 9) }
        after(10_000) shouldBe TrackState.Untracked(lookup = Lookup.Offline)
        world.asked.shouldBeEmpty()
    }

    @Test
    fun `outside the library or without a tracker there is nothing`() = test {
        change { copy(favoriteAt = null) }
        open() shouldBe TrackState.Nothing
        world.has(world.manga(1))
        world.loggedIn.value = emptyList()
        after(1) shouldBe TrackState.Nothing
    }

    // By its ids

    @Test
    fun `with an id Track is one tap, and nothing is looked up before it`() = test(AniList to "5") {
        open() shouldBe TrackState.Untracked(listOf(2), named = listOf(2))
        world.asked.shouldBeEmpty()
        world.isWorkWaiting.shouldBeFalse()
        page.track()
        after(1).shouldBeInstanceOf<TrackState.Tracked>()
        work().shouldBeInstanceOf<TrackState.Tracked>().canUndo.shouldBeTrue()
        world.linked() shouldBe mapOf(2L to 5L)
        page.undo()
        after(1) shouldBe TrackState.Untracked(listOf(2), named = listOf(2))
        world.linked().shouldBeEmpty()
    }

    @Test
    fun `it has no status before it is on a list, and then only that of one it is on`() = test(
        AniList to "5",
        MyAnimeList to "6",
    ) {
        world.loggedIn.value = listOf(world.aniList, world.mal)
        world.said.setLibrary(listOf(1, 2), true)
        open().shouldBeInstanceOf<TrackState.Tracked>().isWaiting.shouldBeTrue()
        world.links.value = listOf(world.link(1, 2, 5))
        val now = after(1).shouldBeInstanceOf<TrackState.Tracked>()
        now.isWaiting.shouldBeFalse()
        now.on.map { it.trackerId } shouldBe listOf(1L, 2L)
        now.isWorking.shouldBeFalse()
        now.furthest.trackerId shouldBe 2
        // Those that aren't there yet are dimmed
        now.on.map { it.place } shouldBe listOf(null, 0.0)
    }

    /** Whether the row says Tracking, and not Queued. */
    private fun isWorking(): Boolean {
        val state = page.state.value.shouldBeInstanceOf<TrackState.Tracked>()
        state.isWaiting.shouldBeTrue()
        return state.isWorking
    }

    @Test
    fun `it is Tracking for a while from the tap, then for longer from each start of the work`() = test(
        AniList to "5",
    ) {
        open()
        page.track()
        after(1)
        isWorking() shouldBe true
        after(1_990)
        isWorking() shouldBe true
        after(20)
        isWorking() shouldBe false

        world.isRunning.value = true
        after(9_990)
        isWorking() shouldBe true
        after(20)
        isWorking() shouldBe false

        // It stops, and is started again
        world.isRunning.value = false
        after(60_000)
        isWorking() shouldBe false
        world.isRunning.value = true
        after(1)
        isWorking() shouldBe true
        // One start after another is no stop
        world.isRunning.value = false
        after(1_000)
        world.isRunning.value = true
        after(3_000)
        isWorking() shouldBe true
        world.isRunning.value = false
        after(2_010)
        isWorking() shouldBe false
    }

    @Test
    fun `work that runs already counts from when the series waits, or its page opens`() = test(AniList to "5") {
        world.isRunning.value = true
        open()
        after(60_000)
        page.track()
        after(9_990)
        isWorking() shouldBe true
        after(20)
        isWorking() shouldBe false
        page.close()
        newPage()
        open()
        after(9_980)
        isWorking() shouldBe true
        after(30)
        isWorking() shouldBe false
    }

    @Test
    fun `offline it is Queued at once, and can be undone, also on a later visit`() = test(AniList to "5") {
        world.isOnline = false
        open()
        page.track()
        after(1)
        isWorking() shouldBe false
        page.close()
        newPage()
        open().shouldBeInstanceOf<TrackState.Tracked>().canUndo.shouldBeTrue()
        isWorking() shouldBe false
        page.undo()
        after(1) shouldBe TrackState.Untracked(listOf(2), named = listOf(2))
        work()
        world.linked().shouldBeEmpty()
    }

    @Test
    fun `where the library is tracked a started series follows by itself`() = test(AniList to "5") {
        world.said.setLibrary(listOf(2), true)
        open().shouldBeInstanceOf<TrackState.Tracked>()
        work()
        world.linked() shouldBe mapOf(2L to 5L)
    }

    @Test
    fun `the row says that MangaBaka looks for the others, and then which it added`() = test(AniList to "5") {
        world.loggedIn.value = listOf(world.aniList, world.mal, world.shikimori)
        world.byId = { _, _ ->
            delay(2000)
            listOf(world.entry(aniList = 5, mal = 6))
        }
        open()
        page.track()
        after(1)
        backgroundScope.launch { world.work() }
        after(400)
        adding() shouldBe null
        after(200)
        adding() shouldBe Adding(isSearching = true)
        after(2000)
        adding() shouldBe Adding(isSearching = false, added = listOf(1))
        page.state.value.shouldBeInstanceOf<TrackState.Tracked>().on.map { it.trackerId } shouldBe listOf(1L, 2L)
    }

    @Test
    fun `where MangaBaka adds none the row goes back to what it was`() = test(AniList to "5") {
        world.loggedIn.value = listOf(world.aniList, world.mal)
        world.byId = { _, _ ->
            delay(2000)
            listOf(world.entry(aniList = 5))
        }
        open() shouldBe TrackState.Untracked(listOf(1, 2), named = listOf(2))
        page.track()
        after(1)
        backgroundScope.launch { world.work() }
        after(600)
        adding() shouldBe Adding(isSearching = true)
        after(2000)
        adding() shouldBe null
    }

    @Test
    fun `an id of a tracker he isn't on is looked up once he tracks it`() = test(Kitsu to "3") {
        world.byId = { _, _ ->
            delay(2000)
            listOf(world.entry(aniList = 5))
        }
        open() shouldBe TrackState.Untracked(listOf(2))
        page.track()
        after(1)
        backgroundScope.launch { world.work() }
        after(600) shouldBe TrackState.Untracked(listOf(2), lookup = Lookup.Searching)
        after(2000).shouldBeInstanceOf<TrackState.Tracked>().adding shouldBe Adding(isSearching = false, listOf(2))
    }

    @Test
    fun `in incognito its ids lead where his tap would, and without one nobody is asked`() = test(Kitsu to "3") {
        world.incognito.value = true
        open() shouldBe TrackState.Untracked(listOf(2))
        world.asked.shouldBeEmpty()
    }

    @Test
    fun `it has no match only once MangaBaka was asked`() = test(Kitsu to "3") {
        world.loggedIn.value = listOf(world.bangumi)
        open() shouldBe TrackState.Untracked()
        world.asked.shouldBeEmpty()
    }

    @Test
    fun `ids that lead nowhere leave only Track, and the list starts on the tracker`() = test(Kitsu to "3") {
        open() shouldBe TrackState.Untracked(listOf(2))
        page.track()
        after(1)
        work()
        page.state.value shouldBe TrackState.Untracked(lookup = Lookup.NoMatch)
        page.close()
        newPage()
        open() shouldBe TrackState.Untracked(lookup = Lookup.NoMatch)

        world.searches[2] = listOf(world.found(2, 5))
        val list = page.list(backgroundScope)
        after(1)
        val now = list.state.value!!
        now.trackerId shouldBe 2L
        now.results.shouldBeInstanceOf<MatchList.Results.Found>().matches.single().ids shouldBe mapOf(AniList to "5")
    }

    @Test
    fun `without a connection it is looked for when the page says so, once each time`() = test {
        world.isOnline = false
        world.byName = { throw UnknownHostException() }
        open()
        lookup() shouldBe Lookup.Offline
        after(60_000)
        world.asked.shouldBeEmpty()

        // Gone again before the answer
        world.isOnline = true
        world.byName = {
            world.isOnline = false
            throw UnknownHostException()
        }
        page.lookAgain()
        after(1)
        lookup() shouldBe Lookup.Offline
        world.asked shouldHaveSize 1

        // Gone and back before the answer
        world.isOnline = true
        world.byName = {
            world.network = mockk()
            throw UnknownHostException()
        }
        page.lookAgain()
        after(1)
        lookup() shouldBe Lookup.Offline
        after(60_000)
        world.asked shouldHaveSize 2

        // MangaBaka is down: that isn't the connection's fault
        world.isOnline = true
        world.byName = { throw UnknownHostException() }
        page.lookAgain()
        after(60_000)
        lookup() shouldBe Lookup.None
        world.asked shouldHaveSize 3

        world.byName = { listOf(world.entry(aniList = 5)) }
        page.lookAgain()
        after(1)
        lookup().shouldBeInstanceOf<Lookup.One>()
        world.asked shouldHaveSize 4
    }

    // The list and the rest

    @Test
    fun `the list searches MangaBaka, then a tracker when the user says so`() = test {
        world.byName = { words ->
            when (words) {
                "Harbour" -> listOf(
                    world.entry(aniList = 1, called = "Harbour lights", id = 1),
                    world.entry(aniList = 2, id = 2, type = "novel", called = "Quay"),
                    world.entry(mal = 3, id = 3),
                    world.entry(aniList = 4, id = 4),
                )

                "x" -> throw IOException()

                "y" -> throw IOException(UnknownHostException())

                "z" -> {
                    world.network = mockk()
                    throw UnknownHostException()
                }

                else -> emptyList()
            }
        }
        val list = page.list(backgroundScope)
        after(1)
        fun results() = list.state.value!!.results
        list.state.value!!.trackerId shouldBe null
        // Novels and those on none of his trackers aren't of use
        results().shouldBeInstanceOf<MatchList.Results.Found>().matches.map { it.ids[MangaBaka] } shouldBe
            listOf("4", "1")
        list.search("Pier")
        after(1)
        results() shouldBe MatchList.Results.NoMatch
        list.search("x")
        after(1)
        results() shouldBe MatchList.Results.NoAnswer(isUnreached = false)
        list.search("y")
        after(1)
        results() shouldBe MatchList.Results.NoAnswer(isUnreached = true)
        list.search("z")
        after(1)
        results() shouldBe MatchList.Results.NoAnswer(isUnreached = true, isOffline = true)
        world.isOnline = false
        list.retry()
        after(1)
        results() shouldBe MatchList.Results.NoAnswer(isUnreached = true, isOffline = true)
        world.isOnline = true

        world.searches[2] = listOf(world.found(2, 5))
        list.searchOn(2)
        after(1)
        results().shouldBeInstanceOf<MatchList.Results.Found>().matches.single().isFromCatalog.shouldBeFalse()
    }

    @Test
    fun `without MangaBaka the list starts on the first tracker, and may still ask it once`() = test {
        world.said.setMangaBaka(false)
        val list = page.list(backgroundScope)
        after(1)
        list.state.value!!.trackerId shouldBe 2L
        world.asked.shouldBeEmpty()
        list.searchOn(null)
        after(1)
        world.asked shouldBe listOf("Harbour")
        world.said.matchesWithMangaBaka().shouldBeFalse()
    }

    @Test
    fun `another match takes the place of the wrong one and leaves the lists alone`() = test {
        world.loggedIn.value = listOf(world.aniList, world.mal)
        open()
        page.track(Match.of(world.entry(aniList = 5, mal = 6)))
        after(1)
        work()
        world.linked() shouldBe mapOf(2L to 5L, 1L to 6L)

        page.track(Match.of(world.entry(aniList = 7)))
        after(1)
        work()
        // The other tracker had only the wrong one
        world.linked() shouldBe mapOf(2L to 7L)
        world.listed shouldBe mapOf(2L to setOf(5L, 7L), 1L to setOf(6L))
    }

    @Test
    fun `another match takes it off where the source had it too, and it stays off there`() = test(MyAnimeList to "6") {
        world.loggedIn.value = listOf(world.aniList, world.mal)
        world.byId = { _, id -> listOf(if (id == "6") world.entry(5, 6) else world.entry(7, 8)) }
        open()
        page.track()
        after(1)
        work()
        world.linked() shouldBe mapOf(2L to 5L, 1L to 6L)
        page.track(Match.of(AniList, world.found(2, 7)))
        after(1)
        work()
        world.linked() shouldBe mapOf(2L to 7L)
        world.said.setLibrary(listOf(2, 1), true)
        world.auto.consider(1)
        work()
        world.linked() shouldBe mapOf(2L to 7L)
    }

    @Test
    fun `a match against the source's ids leads to its own others`() = test(AniList to "5", MyAnimeList to "6") {
        world.loggedIn.value = listOf(world.aniList, world.mal)
        world.byId = { _, id -> listOf(if (id == "7") world.entry(7, 8) else world.entry(5, 6)) }
        open()
        page.track(Match.of(AniList, world.found(2, 7)))
        after(1)
        work()
        world.linked() shouldBe mapOf(2L to 7L, 1L to 8L)
    }

    @Test
    fun `a status or score goes to the entry as it is on the list now`() = test {
        world.links.value = listOf(world.link(1, 2, 5))
        world.onList(2, 5) {
            last_chapter_read = 80.0
            status = 2
        }
        open()
        val said = ArrayList<Pair<StringResource, List<String>>>()
        page.setScore(8, { what, names -> said += what to names })
        after(1)
        val entry = world.lists[2]!!.getValue(5)
        listOf(entry.score, entry.last_chapter_read, entry.status) shouldBe listOf(8.0, 80.0, 2L)
        world.links.value.single().lastReadChapter shouldBe 80.0
        said.shouldBeEmpty()

        world.broken += 2
        page.setStatus(ListStatus.READING, { what, names -> said += what to names })
        after(1)
        entry.status shouldBe 2
        world.links.value.single().status shouldBe 2
        said shouldBe listOf(MR.strings.exception_unknown_host to listOf("AniList"))
    }

    @Test
    fun `the score is of the furthest that has one, the status of the furthest of all`() = test {
        world.loggedIn.value = listOf(world.aniList, world.mal, world.shikimori)
        world.links.value = listOf(
            world.link(1, 2, 5).copy(lastReadChapter = 30.0, status = 2),
            world.link(1, 1, 6).copy(lastReadChapter = 12.0, score = 6.0),
            world.link(1, 4, 7).copy(lastReadChapter = 20.0, score = 8.0),
        )
        val now = open().shouldBeInstanceOf<TrackState.Tracked>()
        now.points shouldBe 8
        now.furthest.trackerId shouldBe 2
        world.links.value = world.links.value.map { it.copy(score = 0.0) }
        after(1).shouldBeInstanceOf<TrackState.Tracked>().points shouldBe null
    }

    @Test
    fun `the score that was picked shows while the tracker has its nearest`() = test {
        val steps = listOf(0.0, 1.0, 4.0, 7.0, 10.0)
        every { world.aniList.getScoreList() } returns steps.map { "$it" }
        every { world.aniList.indexToScore(any()) } answers { steps[firstArg()] }
        world.links.value = listOf(world.link(1, 2, 5))
        world.onList(2, 5)
        open()
        fun points() = (page.state.value as TrackState.Tracked).points
        suspend fun set(points: Int) {
            page.setScore(points, { _, _ -> })
            after(1)
        }
        set(8)
        world.lists[2]!!.getValue(5).score shouldBe 7.0
        points() shouldBe 8
        set(9)
        points() shouldBe 9
        // Changed on the site since
        world.links.value = world.links.value.map { it.copy(score = 4.0) }
        after(1)
        points() shouldBe 4
        set(0)
        points() shouldBe null
    }

    @Test
    fun `held, a match is tracked privately where that is possible`() = test {
        world.loggedIn.value = listOf(world.aniList, world.mal)
        open()
        page.track(Match.of(world.entry(aniList = 5, mal = 6)), isPrivate = true)
        after(1)
        work()
        world.linked() shouldBe mapOf(2L to 5L)
        world.lists[2]!!.getValue(5).private.shouldBeTrue()
        world.finder.missing(world.series.value.getValue(1), isByHand = true).shouldBeEmpty()

        // Add in Each tracker is a tap like any other
        page.trackOn(1, Match.of(MyAnimeList, world.found(1, 6)))
        after(1)
        work()
        world.linked() shouldBe mapOf(2L to 5L, 1L to 6L)
    }

    @Test
    fun `another match is private where the one before was, and public where that was`() = test {
        val shikimori = world.shikimori
        every { shikimori.supportsPrivateTracking } returns true
        world.loggedIn.value = listOf(world.aniList, shikimori)
        world.links.value = listOf(world.link(1, 2, 5, isPrivate = true), world.link(1, 4, 6))
        val sent = ArrayList<Pair<Long, Boolean>>()
        for (tracker in listOf(world.aniList, shikimori)) {
            coEvery { tracker.bind(any(), any()) } answers {
                firstArg<DbTrack>().also { sent += it.tracker_id to it.private }
            }
        }
        open()
        page.track(Match.of(world.entry(aniList = 7, shikimori = 8)))
        after(1)
        work()
        world.linked() shouldBe mapOf(2L to 7L, 4L to 8L)
        sent shouldContainExactlyInAnyOrder listOf(2L to true, 4L to false)

        sent.clear()
        page.trackOn(2, Match.of(AniList, world.found(2, 9)))
        page.trackOn(4, Match.of(Shikimori, world.found(4, 9)))
        after(1)
        work()
        sent shouldContainExactlyInAnyOrder listOf(2L to true, 4L to false)
    }

    @Test
    fun `where the series wasn't, another match is as private as any before, or left out`() = test {
        val shikimori = world.shikimori
        every { shikimori.supportsPrivateTracking } returns true
        world.loggedIn.value = listOf(world.aniList, world.mal, shikimori)
        world.links.value = listOf(world.link(1, 2, 5, isPrivate = true))
        open()
        page.track(Match.of(world.entry(aniList = 7, mal = 8, shikimori = 9)))
        after(1)
        work()
        world.linked() shouldBe mapOf(2L to 7L, 4L to 9L)
        world.links.value.all { it.private }.shouldBeTrue()
        world.lists[1].orEmpty().shouldBeEmpty()
        world.finder.missing(world.series.value.getValue(1), isByHand = true).shouldBeEmpty()

        // Nothing left to track it on: it stays where it was
        val said = ArrayList<String>()
        page.track(Match.of(world.entry(mal = 10))) { said += it }
        after(1)
        work()
        world.linked() shouldBe mapOf(2L to 7L, 4L to 9L)
        said shouldBe listOf("MyAnimeList")
    }

    @Test
    fun `where the series wasn't, another match is public if all before were`() = test {
        world.loggedIn.value = listOf(world.aniList, world.mal)
        world.links.value = listOf(world.link(1, 1, 5))
        open()
        page.track(Match.of(world.entry(aniList = 7, mal = 8)))
        after(1)
        work()
        world.linked() shouldBe mapOf(2L to 7L, 1L to 8L)
        world.links.value.none { it.private }.shouldBeTrue()
    }

    @Test
    fun `another match before the private one is linked is private too`() = test {
        open()
        page.track(Match.of(world.entry(aniList = 5)), isPrivate = true)
        after(1)
        page.track(Match.of(world.entry(aniList = 7)))
        after(1)
        work()
        world.linked() shouldBe mapOf(2L to 7L)
        world.links.value.single().private.shouldBeTrue()
    }

    @Test
    fun `picked for one tracker it can be private too`() = test {
        page.trackOn(2, Match.of(AniList, world.found(2, 5)), isPrivate = true)
        after(1)
        work()
        world.links.value.single().private.shouldBeTrue()
    }

    @Test
    fun `leaving a page that never started leaves the same one's undo alone`() = test(AniList to "5") {
        open()
        page.track()
        after(1)
        work()
        SeriesTracking(1, backgroundScope, world.app).close()
        after(1).shouldBeInstanceOf<TrackState.Tracked>().canUndo.shouldBeTrue()
    }

    @Test
    fun `the popup comes by itself only over a page at its top that nobody touched`() {
        val touches = Touches()
        fun isUntouched(scrolled: Float = 0f) = touches.isUntouched(since = 0, scrolled)
        isUntouched().shouldBeTrue()
        isUntouched(scrolled = 1f).shouldBeFalse()
        touches.heard(isDown = true, isNew = true)
        isUntouched().shouldBeFalse()
        touches.isUntouched(touches.count, 0f).shouldBeFalse()
        touches.heard(isDown = false, isNew = false)
        isUntouched().shouldBeFalse()
        // From here on, as after Undo
        touches.isUntouched(touches.count, 0f).shouldBeTrue()
    }

    @Test
    fun `an entry from a tracker's own list leads to the others`() = test {
        world.loggedIn.value = listOf(world.aniList, world.mal)
        world.byId = { _, _ -> listOf(world.entry(aniList = 5, mal = 6)) }
        open()
        page.track(Match.of(AniList, world.found(2, 5)))
        after(1)
        work()
        world.linked() shouldBe mapOf(2L to 5L, 1L to 6L)
        world.asked.last() shouldBe "AniList 5"
        world.proofs.among(world.series.value.getValue(1), world.links.value) shouldBe setOf(1L)
    }

    @Test
    fun `what is picked for one tracker leaves the others alone`() = test {
        world.loggedIn.value = listOf(world.aniList, world.mal)
        open()
        page.track(Match.of(world.entry(aniList = 5)))
        after(1)
        work()
        world.linked() shouldBe mapOf(2L to 5L)

        world.searches[1] = listOf(world.found(1, 6))
        val list = page.list(backgroundScope, only = 1)
        after(1)
        val now = list.state.value!!
        now.trackerId shouldBe 1L
        page.trackOn(1, now.results.shouldBeInstanceOf<MatchList.Results.Found>().matches.single())
        after(1)
        work()
        world.linked() shouldBe mapOf(2L to 5L, 1L to 6L)
        // MangaBaka gave only the first
        world.proofs.among(world.series.value.getValue(1), world.links.value) shouldBe setOf(2L)
    }

    @Test
    fun `a popup stays until it is folded, and one under the list isn't unasked any more`() = test {
        world.said.setLibrary(listOf(2), true)
        world.byName = { listOf(world.entry(aniList = 5)) }
        val on = PageTracking(page, mockk(), backgroundScope)
        // Never started, there is nothing to end
        on.close()
        on.start()
        val question = after(1).shouldBeInstanceOf<TrackState.Untracked>().asks.shouldBeInstanceOf<TrackPopup.Same>()
        on.open(question, isUnasked = true)
        after(1)
        on.question shouldBe question
        on.isUnasked.shouldBeTrue()
        on.openList()
        on.matches!!.only shouldBe null
        on.isUnasked.shouldBeFalse()
        on.isOpen.shouldBeTrue()
        // Back from the list, after No
        on.closeList()
        on.matches shouldBe null
        on.isOpen.shouldBeFalse()
        on.popup.shouldBeInstanceOf<TrackPopup.Same>()
        on.gone()
        on.popup shouldBe null
    }

    @Test
    fun `the row says where the series is furthest`() {
        fun track(id: Long, place: Double?, score: String? = null) =
            StoryTrack(id, site = null, status = null, place, score)
        furthest(listOf(track(1, 8.0), track(2, 12.0), track(3, 12.0, "7")), mine = 0.0)?.trackerId shouldBe 3
        furthest(listOf(track(1, 8.0), track(2, 8.0)), mine = 0.0)?.trackerId shouldBe 1
        // One that is still being linked has the place of the app
        furthest(listOf(track(1, 8.0), track(2, null)), mine = 9.0)?.trackerId shouldBe 2
        furthest(emptyList(), mine = 9.0) shouldBe null
    }

    @Test
    fun `stop names the trackers whose lists it is still on`() = test(AniList to "5", MyAnimeList to "6") {
        world.loggedIn.value = listOf(world.aniList, world.mal)
        open()
        page.track()
        after(1)
        work()
        world.broken += 1
        var left = emptyList<String>()
        page.stop(isOffLists = true) { left = it }
        after(1) shouldBe TrackState.Untracked(listOf(1, 2), named = listOf(1, 2))
        left shouldBe listOf("MyAnimeList")
    }

    @Test
    fun `a title of the user's own is looked for first, then the source's`() = test {
        world.has(
            world.manga(1, called = "Harbour").edited(SeriesEdits(title = Edit("Quay"))),
            world.manga(2, called = "Harbour").edited(SeriesEdits(title = Edit("Pier"))),
        )
        world.byName =
            { words ->
                listOf(
                    world.entry(aniList = 5, called = "Harbour"),
                    world.entry(aniList = 7, called = "Pier", id = 8),
                ).filter {
                    it.title ==
                        words
                }
            }
        world.titles.find(world.series.value.getValue(1)).await().matches!!.map { it.title } shouldBe listOf("Harbour")
        world.titles.find(world.series.value.getValue(2)).await().matches!!.map { it.title } shouldBe listOf("Pier")
        world.asked.filter { it in listOf("Quay", "Harbour", "Pier") }.distinct() shouldBe
            listOf("Quay", "Harbour", "Pier")
    }
}
