package neiro.track

import eu.kanade.tachiyomi.network.HttpException
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.mockk.clearAllMocks
import io.mockk.coEvery
import io.mockk.every
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import neiro.library.HiddenSeries
import neiro.library.SeriesKey
import neiro.network.Refused
import neiro.series.SeriesSettings
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.MangaTracker.AniList
import tachiyomi.domain.manga.model.MangaTracker.Kitsu
import tachiyomi.domain.manga.model.MangaTracker.MyAnimeList
import tachiyomi.domain.manga.model.MangaTracker.Shikimori
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant
import kotlin.time.measureTime

/** Which series go on which trackers by themselves, how the library follows, and what takes it back. */
class TrackingRulesTest {

    private val world = TrackingWorld(Dispatchers.Unconfined)
    private val auto = world.auto

    @AfterEach
    fun tearDown() = world.close()

    private fun yes(vararg trackers: Long, mangaBaka: Boolean = true) {
        world.said.setMangaBaka(mangaBaka)
        world.said.setLibrary(trackers.toList(), true)
    }

    private fun read(id: Long = 1) = runBlocking {
        auto.onRead(id)
        world.work()
    }

    private fun page(id: Long = 1) = world.series.value.getValue(id)

    private fun pick(id: Long, vararg picks: AutoTracking.Pick) = runBlocking {
        auto.track(id, picks.toList())
        world.work()
    }

    // Any id counts

    @Test
    fun `an id on another tracker leads to the only one the user has`() {
        yes(2)
        world.has(world.manga(1, MyAnimeList to "6"))
        world.byId = { _, _ -> listOf(world.entry(aniList = 5, mal = 6)) }
        read()
        world.linked() shouldBe mapOf(2L to 5L)
        world.matched.among(page(), world.links.value) shouldBe setOf(2L)
        world.asked shouldBe listOf("MyAnimeList 6")
    }

    @Test
    fun `the source's own id wins, and isn't marked as matched`() {
        yes(2, 1)
        world.loggedIn.value = listOf(world.aniList, world.mal)
        world.has(world.manga(1, AniList to "5"))
        world.byId = { _, _ -> listOf(world.entry(aniList = 5, mal = 6)) }
        read()
        world.linked() shouldBe mapOf(2L to 5L, 1L to 6L)
        world.matched.among(page(), world.links.value) shouldBe setOf(1L)
    }

    @Test
    fun `an entry that speaks against the source's ids adds nothing`() {
        yes(2, 1)
        world.loggedIn.value = listOf(world.aniList, world.mal)
        world.has(world.manga(1, AniList to "5", Kitsu to "3"))
        world.byId = { _, _ -> listOf(world.entry(aniList = 7, mal = 6)) }
        read()
        world.linked() shouldBe mapOf(2L to 5L)
    }

    @Test
    fun `without MangaBaka only the source's own ids count, and it isn't asked`() {
        yes(2, 1, mangaBaka = false)
        world.loggedIn.value = listOf(world.aniList, world.mal)
        world.has(world.manga(1, AniList to "5"), world.manga(2, Kitsu to "3"))
        read(1)
        read(2)
        world.linked(1) shouldBe mapOf(2L to 5L)
        world.linked(2).shouldBeEmpty()
        world.asked.shouldBeEmpty()
    }

    @Test
    fun `a Shikimori id links Shikimori and leads nowhere else, MangaBaka finds one there`() {
        yes(2, 4)
        world.loggedIn.value = listOf(world.aniList, world.shikimori)
        world.has(world.manga(1, Shikimori to "4"), world.manga(2, AniList to "5"))
        world.byId = { _, _ -> listOf(world.entry(aniList = 5, shikimori = 8)) }
        read(1)
        world.linked(1) shouldBe mapOf(4L to 4L)
        world.asked.shouldBeEmpty()
        read(2)
        world.linked(2) shouldBe mapOf(2L to 5L, 4L to 8L)
    }

    @Test
    fun `a name where a tracker has numbers links nothing`() {
        yes(2)
        world.has(world.manga(1, AniList to "harbour"))
        world.searches[2] = listOf(world.found(2, 77))
        read()
        world.linked().shouldBeEmpty()
        count(2) shouldBe 0
    }

    @Test
    fun `once the user picked another entry than the source names, its others stay off`() {
        yes(2, 1)
        world.loggedIn.value = listOf(world.aniList, world.mal)
        world.has(world.manga(1, AniList to "5", MyAnimeList to "6"))
        world.links.value = listOf(world.link(1, 2, 7))
        world.byId = { _, _ -> listOf(world.entry(aniList = 5, mal = 6)) }
        read()
        count(1) shouldBe 0
        world.linked() shouldBe mapOf(2L to 7L)
        world.asked.shouldBeEmpty()
    }

    // The library

    private fun library() {
        world.has(
            world.manga(1, AniList to "11"),
            world.manga(2, MyAnimeList to "12"),
            world.manga(3, Kitsu to "13"),
            world.manga(4),
            world.manga(5, AniList to "15"),
            world.manga(6, AniList to "16"),
            world.manga(7, Shikimori to "17"),
        )
        world.unread += 5
        world.links.value = listOf(world.link(6, 2, 16))
        world.byId =
            { site, id -> if (site == Kitsu) emptyList() else listOf(world.entry(id.toInt() + 10, id.toInt())) }
    }

    private fun count(vararg trackers: Long) = runBlocking { auto.countLibrary(trackers.toList()).count }

    private fun run() = runBlocking { auto.libraryRun.first() }

    @Test
    fun `the count is of started series not there yet whose ids can lead there`() {
        library()
        count(2) shouldBe 1
        world.said.setMangaBaka(true)
        count(2) shouldBe 3
        HiddenSeries.publish(hidden = emptySet(), locked = setOf(1))
        count(2) shouldBe 2
        world.incognito.value = true
        count(2) shouldBe 0
    }

    @Test
    fun `its covers are those read last, a dozen at most, and none gives a locked series away`() = runBlocking<Unit> {
        world.has(*(1L..20L).map { world.manga(it, AniList to "$it") }.toTypedArray())
        // 1 was marked read and never opened
        (2L..20L).forEach { world.lastRead[it] = Instant.fromEpochSeconds(if (it == 7L) 100 else it) }
        world.unread += 19
        HiddenSeries.publish(hidden = setOf(18), locked = setOf(18, 20))
        val found = auto.countLibrary(listOf(2))
        found.count shouldBe 17
        found.first.map { it.id } shouldBe listOf(7L, 17, 16, 15, 14, 13, 12, 11, 10, 9, 8, 6)
        world.unread += (2L..20L)
        auto.countLibrary(listOf(2)).first.map { it.id } shouldBe listOf(1L)
    }

    @Test
    fun `after yes the library follows, and only series MangaBaka is asked about are counted`() = runBlocking<Unit> {
        library()
        auto.matchWithMangaBaka(true)
        world.isWorkWaiting.shouldBeFalse()
        auto.trackLibrary(listOf(2), true)
        world.isWorkWaiting.shouldBeTrue()

        // Until there is a connection it says nothing
        run() shouldBe null
        world.isRunning.value = true
        run() shouldBe LibraryRun(total = 2)
        world.work() shouldBe AutoTracking.Outcome.DONE
        run() shouldBe LibraryRun(total = 2, done = 2, matched = 1)
        world.links.value.map { it.mangaId to it.remoteId } shouldContainExactlyInAnyOrder
            listOf(1L to 11L, 2L to 22L, 6L to 16L)

        world.isRunning.value = false
        run()!!.isOver.shouldBeTrue()
        auto.forgetLibraryRun()
        run() shouldBe null
        // What is known to be nowhere isn't gone after again
        count(2) shouldBe 0
    }

    @Test
    fun `new ids bring only their series`() = runBlocking<Unit> {
        library()
        yes(2)
        auto.lineUpLibrary(only = setOf(1))
        world.work() shouldBe AutoTracking.Outcome.DONE
        // 6 was there before
        world.links.value.map { it.mangaId } shouldContainExactlyInAnyOrder listOf(1L, 6L)
        world.linked(1) shouldBe mapOf(2L to 11L)
    }

    @Test
    fun `without MangaBaka the library is linked with nothing to say`() = runBlocking<Unit> {
        library()
        auto.trackLibrary(listOf(2), true)
        world.isRunning.value = true
        run() shouldBe null
        world.work()
        run() shouldBe null
        world.linked(1) shouldBe mapOf(2L to 11L)
    }

    @Test
    fun `not now links nothing`() = runBlocking<Unit> {
        library()
        auto.matchWithMangaBaka(true)
        auto.trackLibrary(listOf(2), false)
        world.isWorkWaiting.shouldBeFalse()
        read(1)
        world.linked(1).shouldBeEmpty()
    }

    @Test
    fun `a long run goes on where it was, one without an answer too`() = runBlocking<Unit> {
        library()
        world.said.setMangaBaka(true)
        auto.trackLibrary(listOf(2), true)
        world.isRunning.value = true
        auto.run(longest = -Duration.INFINITE) shouldBe AutoTracking.Outcome.MORE
        world.linked(1) shouldBe mapOf(2L to 11L)

        val answers = world.byId
        world.byId = { _, _ -> throw IOException() }
        world.isOnline = false
        repeat(9) { world.work() shouldBe AutoTracking.Outcome.LATER }
        run() shouldBe LibraryRun(total = 2)
        world.isOnline = true
        world.byId = answers
        world.work() shouldBe AutoTracking.Outcome.DONE
        run() shouldBe LibraryRun(total = 2, done = 2, matched = 1)
    }

    @Test
    fun `one MangaBaka never answers comes to an end`() = runBlocking<Unit> {
        library()
        world.said.setMangaBaka(true)
        world.byId = { _, _ -> throw IOException() }
        auto.trackLibrary(listOf(2), true)
        world.isRunning.value = true
        // The first links the one that needs no answer
        repeat(5) { world.work() shouldBe AutoTracking.Outcome.LATER }
        world.work() shouldBe AutoTracking.Outcome.FAILED
        run() shouldBe LibraryRun(total = 2, done = 2)
    }

    @Test
    fun `a long run MangaBaka never answers comes to an end too`() = runBlocking<Unit> {
        world.has(world.manga(1, MyAnimeList to "12"), world.manga(2, MyAnimeList to "13"))
        world.byId = { _, _ -> throw IOException() }
        yes(2)
        auto.lineUpLibrary()
        repeat(4) { auto.run(longest = -Duration.INFINITE) shouldBe AutoTracking.Outcome.LATER }
        auto.run(longest = -Duration.INFINITE) shouldBe AutoTracking.Outcome.FAILED
    }

    @Test
    fun `when MangaBaka wants to be left alone the run waits and isn't given up`() = runBlocking<Unit> {
        world.has(world.manga(1, MyAnimeList to "12"))
        world.byId = { _, _ -> throw HttpException(429) }
        world.restsFor = 1.hours
        yes(2)
        auto.lineUpLibrary()
        repeat(9) { world.work() shouldBe AutoTracking.Outcome.LATER }
        auto.restsFor shouldBe 1.hours
        world.byId = { _, _ -> listOf(world.entry(aniList = 22, mal = 12)) }
        world.work() shouldBe AutoTracking.Outcome.DONE
        world.linked() shouldBe mapOf(2L to 22L)
    }

    // Refused, and logged out

    @Test
    fun `a pick that is refused is tried once and told of in the tracker's words`() = runBlocking<Unit> {
        world.has(world.manga(1))
        world.refusing[2] = { Refused("Too many chapters") }
        pick(1, AutoTracking.Pick(2, "5"))
        failuresOf(auto.picks(1).first()) shouldBe mapOf(Failure.Said("Too many chapters") to listOf(2L))
        world.work() shouldBe AutoTracking.Outcome.DONE
        world.tries shouldBe listOf(2L)

        // Without words, and where it only couldn't be reached
        world.refusing[2] = { Refused(null) }
        pick(1, AutoTracking.Pick(2, "5"))
        failuresOf(auto.picks(1).first()) shouldBe mapOf(Failure.NotTracked to listOf(2L))
        world.refusing[2] = { IOException() }
        auto.track(1, listOf(AutoTracking.Pick(2, "5")))
        world.work() shouldBe AutoTracking.Outcome.LATER
        failuresOf(auto.picks(1).first()) shouldBe emptyMap()
    }

    @Test
    fun `an entry the source names that is refused holds up nothing and is told of once`() = runBlocking<Unit> {
        world.loggedIn.value = listOf(world.aniList, world.mal)
        world.has(world.manga(1, AniList to "11", MyAnimeList to "12"))
        world.refusing[1] = { HttpException(400) }
        yes(2, 1)
        // Nobody is there to be told
        read()
        world.linked() shouldBe mapOf(2L to 11L)
        world.tries shouldBe listOf(1L, 2L)
        auto.picks(1).first().shouldBeEmpty()

        auto.trackByIds(page())
        world.work() shouldBe AutoTracking.Outcome.DONE
        failuresOf(auto.picks(1).first()) shouldBe mapOf(Failure.Said("HTTP error 400") to listOf(1L))
        auto.forgetFailed(1)
        auto.open(1)
        read()
        auto.picks(1).first().shouldBeEmpty()
    }

    @Test
    fun `a run through the library goes on after a new login`() = runBlocking<Unit> {
        world.has(world.manga(1, AniList to "11"), world.manga(2, AniList to "12"), world.manga(3, AniList to "13"))
        world.trackPreferences.setCredentials(world.aniList, "me", "one")
        world.refusing[2] = {
            if (world.tries.size == 1) {
                null
            } else {
                world.loggedOut += 2
                IOException("Log in")
            }
        }
        auto.trackLibrary(listOf(2), true)
        world.work() shouldBe AutoTracking.Outcome.DONE
        world.links.value.size shouldBe 1
        auto.awaitsLogin.first() shouldBe setOf(2L)

        world.refusing.clear()
        world.isWorkWaiting.shouldBeFalse()
        world.loggedOut.clear()
        world.trackPreferences.setCredentials(world.aniList, "me", "two")
        world.isWorkWaiting.shouldBeTrue()
        auto.awaitsLogin.first().shouldBeEmpty()
        world.work() shouldBe AutoTracking.Outcome.DONE
        world.links.value.map { it.remoteId } shouldContainExactlyInAnyOrder listOf(11L, 12L, 13L)
    }

    @Test
    fun `a login the site doesn't take any more ends the run for that tracker at the first series`() =
        runBlocking<Unit> {
            world.has(world.manga(1, AniList to "11"), world.manga(2, AniList to "12"))
            world.trackPreferences.setCredentials(world.aniList, "me", "one")
            world.refusing[2] = { HttpException(401) }
            auto.trackLibrary(listOf(2), true)
            world.work() shouldBe AutoTracking.Outcome.DONE
            world.tries shouldBe listOf(2L)
            auto.awaitsLogin.first() shouldBe setOf(2L)
            // The same one again is no reason to
            world.trackPreferences.setCredentials(world.aniList, "me", "one")
            world.isWorkWaiting.shouldBeFalse()
            world.refusing.clear()
            world.trackPreferences.trackToken(world.aniList).set("new")
            world.work()
            world.links.value.size shouldBe 2
        }

    @Test
    fun `a pick for a tracker that is logged out asks for the login`() = runBlocking<Unit> {
        world.has(world.manga(1))
        world.refusing[2] = {
            world.loggedOut += 2
            IOException()
        }
        pick(1, AutoTracking.Pick(2, "5"))
        failuresOf(auto.picks(1).first()) shouldBe mapOf(Failure.LoggedOut to listOf(2L))
        pick(1, AutoTracking.Pick(2, "6"))
        failuresOf(auto.picks(1).first()) shouldBe mapOf(Failure.LoggedOut to listOf(2L))
        world.tries shouldBe listOf(2L)
        auto.awaitsLogin.first().shouldBeEmpty()
    }

    @Test
    fun `incognito turned on later stops what is in line`() = runBlocking<Unit> {
        library()
        yes(2)
        auto.lineUpLibrary()
        world.incognito.value = true
        world.work() shouldBe AutoTracking.Outcome.DONE
        world.asked.shouldBeEmpty()
        world.links.value.map { it.mangaId } shouldBe listOf(6L)
        // Nor has it failed
        auto.failed.get().shouldBeEmpty()
    }

    @Test
    fun `thousands of series are written now and then, and those MangaBaka lacks aren't asked about again`() =
        runBlocking<Unit> {
            val all = (1L..3000L).map { world.manga(it, MyAnimeList to "$it") }
            world.has(*all.toTypedArray())
            world.byId = { _, id ->
                // Mocks keep every call with its stack, more than the heap holds
                if (id.toInt() % 100 == 0) clearAllMocks(answers = false, childMocks = false)
                if (id.toInt() % 2 == 0) emptyList() else listOf(world.entry(aniList = id.toInt() + 9000, id.toInt()))
            }
            yes(2)
            auto.lineUpLibrary()
            val edits = world.preferences.edits
            val written = world.preferences.written
            val took = measureTime { world.work() shouldBe AutoTracking.Outcome.DONE }
            println(
                "Tracking 3000 series: $took, ${world.preferences.edits - edits} writes, " +
                    "${(world.preferences.written - written) / 1000} kB",
            )
            world.links.value.size shouldBe 1500
            // Every ten seconds, and at the end
            (world.preferences.edits - edits < 100).shouldBeTrue()
            count(2) shouldBe 0
            world.asked.size shouldBe 3000
        }

    @Test
    fun `what the user took off stays off the library run`() = runBlocking<Unit> {
        library()
        yes(2)
        auto.stop(page(1), isOffLists = false).shouldBeEmpty()
        auto.onUnlinked(6, 2)
        world.links.value = emptyList()
        count(2) shouldBe 2
    }

    // Taking it back

    @Test
    fun `undo takes back what this visit linked, off the list only what is new there`() = runBlocking<Unit> {
        yes(2, 1)
        world.loggedIn.value = listOf(world.aniList, world.mal)
        world.has(world.manga(1, AniList to "5", MyAnimeList to "6"))
        world.onList(2, 5)
        auto.open(1)
        read()
        auto.canUndo(1).first().shouldBeTrue()
        auto.undo(page())
        world.linked().shouldBeEmpty()
        world.listed shouldBe mapOf(2L to setOf(5L), 1L to emptySet<Long>())
        auto.canUndo(1).first().shouldBeFalse()
        read()
        world.linked().shouldBeEmpty()
    }

    @Test
    fun `undo leaves what was linked before, and nothing can be undone on the next visit`() = runBlocking<Unit> {
        yes(2, 1)
        world.loggedIn.value = listOf(world.aniList, world.mal)
        world.has(world.manga(1, AniList to "5", MyAnimeList to "6"))
        world.links.value = listOf(world.link(1, 2, 5))
        auto.open(1)
        read()
        auto.undo(page())
        world.linked() shouldBe mapOf(2L to 5L)

        auto.close(1)
        auto.trackByIds(page())
        world.work()
        world.linked() shouldBe mapOf(2L to 5L, 1L to 6L)
        auto.canUndo(1).first().shouldBeFalse()
    }

    @Test
    fun `undo while it waits for its turn links nothing`() = runBlocking<Unit> {
        yes(2)
        world.has(world.manga(1, AniList to "5"))
        auto.open(1)
        auto.onRead(1)
        auto.canUndo(1).first().shouldBeTrue()
        auto.undo(page())
        world.work()
        world.linked().shouldBeEmpty()
    }

    @Test
    fun `undo leaves an entry alone that was on the list and picked since`() = runBlocking<Unit> {
        world.has(world.manga(1))
        world.onList(2, 9)
        auto.open(1)
        pick(1, AutoTracking.Pick(2, "5"))
        auto.unlink(page(), setOf(2))
        pick(1, AutoTracking.Pick(2, "9"))
        auto.undo(page())
        world.linked().shouldBeEmpty()
        world.listed shouldBe mapOf(2L to setOf(5L, 9L))
    }

    @Test
    fun `what was put on another entry can't be undone`() = runBlocking<Unit> {
        world.has(world.manga(1))
        world.onList(2, 9)
        auto.open(1)
        pick(1, AutoTracking.Pick(2, "5"))
        auto.canUndo(1).first().shouldBeTrue()
        auto.track(1, listOf(AutoTracking.Pick(2, "9", isChange = true)))
        auto.canUndo(1).first().shouldBeFalse()
        world.work()
        auto.canUndo(1).first().shouldBeFalse()
        auto.undo(page())
        world.linked() shouldBe mapOf(2L to 9L)
        world.listed shouldBe mapOf(2L to setOf(5L, 9L))

        // Nor on the next visit, while it waits
        auto.close(1)
        auto.open(1)
        auto.track(1, listOf(AutoTracking.Pick(2, "5", isChange = true)))
        auto.close(1)
        auto.open(1)
        auto.canUndo(1).first().shouldBeFalse()
    }

    @Test
    fun `undo also keeps it off a tracker MangaBaka is still asked for`() = runBlocking<Unit> {
        yes(2, 1, 4)
        world.loggedIn.value = listOf(world.aniList, world.mal, world.shikimori)
        world.has(world.manga(1, AniList to "5", MyAnimeList to "6"))
        world.links.value = listOf(world.link(1, 2, 5))
        world.byId = { _, _ -> throw IOException() }
        auto.open(1)
        read()
        world.linked().keys shouldBe setOf(2L, 1L)
        auto.undo(page())
        world.byId = { _, _ -> listOf(world.entry(aniList = 5, mal = 6, shikimori = 8)) }
        read()
        world.linked() shouldBe mapOf(2L to 5L)
    }

    @Test
    fun `a page open twice keeps its undo until both are left`() = runBlocking<Unit> {
        yes(2)
        world.has(world.manga(1, AniList to "5"))
        auto.open(1)
        read()
        auto.open(1)
        auto.canUndo(1).first().shouldBeTrue()
        auto.close(1)
        auto.canUndo(1).first().shouldBeTrue()
        auto.close(1)
        auto.canUndo(1).first().shouldBeFalse()
    }

    @Test
    fun `a tracker that links by itself says nothing of the others when it's unlinked`() {
        yes(2)
        world.has(world.manga(1, AniList to "5"))
        auto.onUnlinked(1, 6)
        read()
        world.linked() shouldBe mapOf(2L to 5L)
    }

    // What waits for a connection

    private fun remove(id: Long) = world.has(page(id).copy(favoriteAt = null))

    @Test
    fun `what waits goes along when the series is migrated`() = runBlocking<Unit> {
        world.said.setMangaBaka(false)
        world.loggedIn.value = listOf(world.aniList, world.mal)
        world.has(world.manga(1), world.manga(2), world.manga(3, AniList to "5"), world.manga(4, MyAnimeList to "6"))
        auto.track(1, listOf(AutoTracking.Pick(2, "9", isInLibrary = true)))
        auto.trackByIds(page(3))
        world.settings.set(SeriesKey.of(page(1)), SeriesSettings.TRACKING_SCORE, "8")
        auto.onMigrated(page(1), page(2))
        world.settings.get(SeriesKey.of(page(2)), SeriesSettings.TRACKING_SCORE) shouldBe "8"
        auto.onMigrated(page(3), page(4))
        remove(1)
        remove(3)
        world.work() shouldBe AutoTracking.Outcome.DONE
        (1L..4L).map { world.linked(it) } shouldBe
            listOf(emptyMap(), mapOf(2L to 9L), emptyMap(), mapOf(1L to 6L))
    }

    @Test
    fun `what waits is dropped when the series leaves the library`() = runBlocking<Unit> {
        world.has(world.manga(1), world.manga(2, AniList to "5"))
        auto.track(1, listOf(AutoTracking.Pick(2, "9", isInLibrary = true)))
        auto.trackByIds(page(2))
        remove(1)
        remove(2)
        world.work() shouldBe AutoTracking.Outcome.DONE
        world.links.value.shouldBeEmpty()
        world.lists.shouldBeEmpty()
    }

    // Privately

    private fun isPrivate(tracker: Long = 2) = world.lists[tracker]!!.values.single().private

    @Test
    fun `tracked privately it goes only where entries are private, and stays off the others`() = runBlocking<Unit> {
        world.loggedIn.value = listOf(world.mal, world.aniList)
        world.has(world.manga(1, AniList to "5", MyAnimeList to "6"))
        auto.trackByIds(page(), isPrivate = true)
        auto.pendingNow(1).map { it.trackerId } shouldBe listOf(2L)
        world.work()
        world.linked() shouldBe mapOf(2L to 5L)
        isPrivate().shouldBeTrue()
        yes(2, 1)
        read()
        world.linked() shouldBe mapOf(2L to 5L)

        // Public, once the user says so
        auto.stop(page(), isOffLists = true).shouldBeEmpty()
        auto.trackByIds(page())
        world.work()
        world.linked().keys shouldBe setOf(1L, 2L)
        isPrivate().shouldBeFalse()
    }

    @Test
    fun `what MangaBaka adds to a private one is private too`() = runBlocking<Unit> {
        world.loggedIn.value = listOf(world.mal, world.aniList)
        world.has(world.manga(1, Kitsu to "3"), world.manga(2, AniList to "15"))
        world.byId = { site, _ ->
            listOf(if (site == Kitsu) world.entry(aniList = 5, mal = 6) else world.entry(aniList = 15, mal = 16))
        }
        world.said.setMangaBaka(true)
        auto.trackByIds(page(), isPrivate = true)
        world.work()
        world.linked() shouldBe mapOf(2L to 5L)
        isPrivate().shouldBeTrue()

        // One that is private on the list already
        yes(2, 1)
        world.lists.clear()
        world.onList(2, 15) { private = true }
        read(2)
        world.linked(2) shouldBe mapOf(2L to 15L)
        read(2)
        world.linked(2) shouldBe mapOf(2L to 15L)
    }

    @Test
    fun `what the source names later for a private one is private too, or left out`() = runBlocking<Unit> {
        world.loggedIn.value = listOf(world.mal, world.aniList)
        yes(2, 1, mangaBaka = false)
        world.has(world.manga(1, AniList to "5"), world.manga(2, MyAnimeList to "16"), world.manga(3, AniList to "7"))
        world.links.value = listOf(
            // On one without private entries, as if it had them
            world.link(1, 1, 6, isPrivate = true),
            world.link(2, 2, 15, isPrivate = true),
            world.link(3, 1, 8),
        )
        count(2, 1) shouldBe 2
        (1L..3L).forEach(auto::onNewId)
        auto.lineUpNew()
        world.work() shouldBe AutoTracking.Outcome.DONE
        world.linked(1) shouldBe mapOf(1L to 6L, 2L to 5L)
        world.linked(2) shouldBe mapOf(2L to 15L)
        world.lists[2]!!.mapValues { it.value.private } shouldBe mapOf(5L to true, 7L to false)

        // Nor once a chapter is read
        read(2)
        world.linked(2) shouldBe mapOf(2L to 15L)
        auto.trackByIds(page(2))
        world.work()
        world.linked(2).keys shouldBe setOf(1L, 2L)
    }

    @Test
    fun `beside one that is private on the list already the others are private or left out`() = runBlocking<Unit> {
        world.loggedIn.value = listOf(world.aniList, world.mal, world.shikimori)
        every { world.shikimori.supportsPrivateTracking } returns true
        yes(2, 1, 4)
        world.has(world.manga(1, AniList to "5", MyAnimeList to "6"))
        world.byId = { _, _ -> listOf(world.entry(aniList = 5, mal = 6, shikimori = 8)) }
        world.onList(2, 5) { private = true }
        // The app reads this one first
        world.trackerManager.loggedInTrackers().first() shouldBe world.mal
        read()
        world.linked() shouldBe mapOf(2L to 5L, 4L to 8L)
        world.lists[1].orEmpty().shouldBeEmpty()
        isPrivate(4).shouldBeTrue()
    }

    @Test
    fun `nothing is added while a list that may have it private can't be read`() = runBlocking<Unit> {
        world.loggedIn.value = listOf(world.mal, world.aniList, world.shikimori)
        yes(2, 1, 4, mangaBaka = false)
        world.has(
            world.manga(1, AniList to "5", MyAnimeList to "6", Shikimori to "8"),
            world.manga(2, AniList to "15", MyAnimeList to "16"),
        )
        world.onList(4, 8)
        world.broken += 2
        auto.lineUpLibrary()
        world.work() shouldBe AutoTracking.Outcome.LATER
        // What is on a list already is no news to anyone
        world.linked(1) shouldBe mapOf(4L to 8L)
        world.linked(2).shouldBeEmpty()
        world.tries.shouldBeEmpty()

        world.broken.clear()
        world.onList(2, 5) { private = true }
        world.work() shouldBe AutoTracking.Outcome.DONE
        world.linked(1) shouldBe mapOf(4L to 8L, 2L to 5L)
        world.linked(2) shouldBe mapOf(1L to 16L, 2L to 15L)
    }

    @Test
    fun `nor while MangaBaka doesn't say what to look for there`() = runBlocking<Unit> {
        world.loggedIn.value = listOf(world.mal, world.aniList)
        yes(2, 1)
        world.has(world.manga(1, MyAnimeList to "6"))
        world.byId = { _, _ -> throw IOException() }
        read()
        world.linked().shouldBeEmpty()
        world.byId = { _, _ -> listOf(world.entry(aniList = 5, mal = 6)) }
        world.onList(2, 5) { private = true }
        world.work() shouldBe AutoTracking.Outcome.DONE
        world.linked() shouldBe mapOf(2L to 5L)
    }

    @Test
    fun `a lost login holds nothing back, and what was missed follows with a new one`() = runBlocking<Unit> {
        world.loggedIn.value = listOf(world.mal, world.aniList)
        world.trackPreferences.setCredentials(world.aniList, "me", "one")
        yes(2, 1)
        world.byId = { _, _ -> listOf(world.entry(aniList = 15, mal = 16)) }
        world.has(world.manga(1, AniList to "5", MyAnimeList to "6"), world.manga(2, AniList to "15"))
        auto.onRead(1)
        // In line already
        world.loggedOut += 2
        world.work() shouldBe AutoTracking.Outcome.DONE
        world.linked() shouldBe mapOf(1L to 6L)
        auto.awaitsLogin.first() shouldBe setOf(2L)
        // And one that comes later
        read(2)
        world.linked(2) shouldBe mapOf(1L to 16L)
        world.loggedOut.clear()
        world.trackPreferences.setCredentials(world.aniList, "me", "two")
        world.work() shouldBe AutoTracking.Outcome.DONE
        world.linked() shouldBe mapOf(1L to 6L, 2L to 5L)
        world.linked(2) shouldBe mapOf(1L to 16L, 2L to 15L)
    }

    @Test
    fun `nor does a login that is refused, while the app takes him for logged in`() = runBlocking<Unit> {
        world.loggedIn.value = listOf(world.mal, world.aniList)
        yes(2, 1, mangaBaka = false)
        world.has(
            world.manga(1, AniList to "5", MyAnimeList to "6"),
            world.manga(2, AniList to "15", MyAnimeList to "16"),
        )
        coEvery { world.aniList.listed(any()) } answers {
            world.reads += 2
            throw HttpException(401)
        }
        auto.lineUpLibrary()
        world.work() shouldBe AutoTracking.Outcome.DONE
        world.links.value.map { it.trackerId to it.remoteId } shouldContainExactlyInAnyOrder listOf(1L to 6L, 1L to 16L)
        // Asked once for all
        world.reads.count { it == 2L } shouldBe 1
    }

    @Test
    fun `an entry known to be private keeps the others private while its tracker is logged out`() = runBlocking<Unit> {
        world.loggedIn.value = listOf(world.mal, world.aniList, world.shikimori)
        every { world.shikimori.supportsPrivateTracking } returns true
        yes(1, 4, mangaBaka = false)
        world.has(world.manga(1, AniList to "5", MyAnimeList to "6", Shikimori to "8"))
        world.links.value = listOf(world.link(1, 2, 5, isPrivate = true))
        world.loggedOut += 2
        read()
        world.linked() shouldBe mapOf(2L to 5L, 4L to 8L)
        isPrivate(4).shouldBeTrue()
    }

    @Test
    fun `a tap on Track tracks what MangaBaka gave while a login is lost, or says why not`() = runBlocking<Unit> {
        world.loggedIn.value = listOf(world.mal, world.aniList)
        world.said.setMangaBaka(true)
        world.has(world.manga(1, AniList to "5"))
        world.byId = { _, _ -> listOf(world.entry(aniList = 5, mal = 6)) }
        coEvery { world.aniList.listed(any()) } throws HttpException(401)
        auto.trackByIds(page())
        world.work() shouldBe AutoTracking.Outcome.DONE
        world.linked() shouldBe mapOf(1L to 6L)
        failuresOf(auto.picks(1).first()) shouldBe mapOf(Failure.LoggedOut to listOf(2L))

        // Logged out, there is no word to say of it
        world.links.value = emptyList()
        world.lists.clear()
        auto.forgetFailed(1)
        world.loggedOut += 2
        auto.trackByIds(page())
        world.work() shouldBe AutoTracking.Outcome.DONE
        world.linked() shouldBe mapOf(1L to 6L)
        auto.picks(1).first().shouldBeEmpty()
    }

    @Test
    fun `what the source names waits for no other list when he tapped Track himself`() = runBlocking<Unit> {
        world.loggedIn.value = listOf(world.mal, world.aniList)
        world.has(world.manga(1, AniList to "5", MyAnimeList to "6"))
        world.broken += 2
        auto.trackByIds(page())
        world.work() shouldBe AutoTracking.Outcome.LATER
        world.linked() shouldBe mapOf(1L to 6L)
    }

    @Test
    fun `each list is read once for a series`() = runBlocking<Unit> {
        world.loggedIn.value = listOf(world.mal, world.aniList, world.shikimori)
        yes(2, 1, 4)
        world.has(*(1L..40L).map { world.manga(it, AniList to "$it") }.toTypedArray())
        world.byId = { _, id -> id.toInt().let { listOf(world.entry(aniList = it, mal = it, shikimori = it)) } }
        (1L..20L).forEach { world.onList(2, it) }
        auto.lineUpLibrary()
        world.work() shouldBe AutoTracking.Outcome.DONE
        world.links.value.size shouldBe 120
        world.reads.groupingBy { it }.eachCount() shouldBe mapOf(1L to 40, 2L to 40, 4L to 40)
    }

    @Test
    fun `tracked privately it is so on trackers he logs in to later too, or not there at all`() = runBlocking<Unit> {
        every { world.shikimori.supportsPrivateTracking } returns true
        world.has(world.manga(1, AniList to "5", MyAnimeList to "6", Shikimori to "8"))
        world.broken += 2
        auto.trackByIds(page(), isPrivate = true)
        world.work() shouldBe AutoTracking.Outcome.LATER
        world.loggedIn.value += listOf(world.mal, world.shikimori)
        world.broken.clear()
        world.work() shouldBe AutoTracking.Outcome.DONE
        world.linked() shouldBe mapOf(2L to 5L, 4L to 8L)
        listOf(2L, 4L).all(::isPrivate).shouldBeTrue()
    }

    @Test
    fun `tracked privately in vain it doesn't become public with the library`() = runBlocking<Unit> {
        every { world.shikimori.supportsPrivateTracking } returns true
        world.has(world.manga(1, AniList to "5", MyAnimeList to "6", Shikimori to "8"))
        coEvery { world.aniList.search(any()) } returns emptyList()
        auto.trackByIds(page(), isPrivate = true)
        world.work() shouldBe AutoTracking.Outcome.DONE
        world.linked().shouldBeEmpty()

        world.loggedIn.value += listOf(world.mal, world.shikimori)
        yes(1, 4, mangaBaka = false)
        count(1) shouldBe 0
        read()
        world.linked() shouldBe mapOf(4L to 8L)
        isPrivate(4).shouldBeTrue()
        // Until he says otherwise
        auto.trackByIds(page())
        world.work()
        world.linked().keys shouldBe setOf(1L, 4L)
    }

    @Test
    fun `new ids are in line as soon as whoever found them is done`() = runBlocking<Unit> {
        yes(2)
        world.has(world.manga(1, AniList to "5"), world.manga(2, AniList to "6"))
        auto.onNewId(1)
        world.isWorkWaiting.shouldBeFalse()
        auto.lineUpNew()
        world.isWorkWaiting.shouldBeTrue()
        world.work()
        world.linked(1) shouldBe mapOf(2L to 5L)
        world.linked(2).shouldBeEmpty()
        auto.lineUpNew()
        world.isWorkWaiting.shouldBeFalse()
    }

    @Test
    fun `stop takes it off for good, off the lists where that works, and Track brings it back`() = runBlocking<Unit> {
        yes(2, 1)
        world.loggedIn.value = listOf(world.aniList, world.mal)
        world.has(world.manga(1, AniList to "5", MyAnimeList to "6"))
        read()
        world.broken += 1
        auto.stop(page(), isOffLists = true) shouldBe listOf(1L)
        world.linked().shouldBeEmpty()
        world.listed shouldBe mapOf(2L to emptySet<Long>(), 1L to setOf(6L))
        world.broken.clear()

        // Not on one the user logs in to later either
        world.loggedIn.value += world.shikimori
        yes(4)
        read()
        world.linked().shouldBeEmpty()
        auto.trackByIds(page())
        world.work()
        world.linked().keys shouldBe setOf(2L, 1L)
    }

    @Test
    fun `the mark goes with its link and along to where the series is migrated`() {
        yes(2)
        world.has(world.manga(1, MyAnimeList to "6"), world.manga(2))
        world.byId = { _, _ -> listOf(world.entry(aniList = 5, mal = 6)) }
        read()
        auto.onMigrated(page(1), page(2))
        world.matched.among(page(2), listOf(world.link(2, 2, 5))) shouldBe setOf(2L)
        world.matched.among(page(2), listOf(world.link(2, 2, 7))).shouldBeEmpty()
        auto.onUnlinked(1, 2)
        world.matched.among(page(1), listOf(world.link(1, 2, 5))).shouldBeEmpty()
    }
}
