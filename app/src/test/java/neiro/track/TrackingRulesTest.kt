package neiro.track

import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import neiro.library.HiddenSeries
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.MangaTracker.AniList
import tachiyomi.domain.manga.model.MangaTracker.Kitsu
import tachiyomi.domain.manga.model.MangaTracker.MyAnimeList
import tachiyomi.domain.manga.model.MangaTracker.Shikimori
import java.io.IOException
import kotlin.time.Duration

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

    private fun count(vararg trackers: Long) = runBlocking { auto.countLibrary(trackers.toList()) }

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
        world.lists[2] = hashSetOf(5)
        auto.open(1)
        read()
        auto.canUndo(1).first().shouldBeTrue()
        auto.undo(page())
        world.linked().shouldBeEmpty()
        world.lists.toMap<Long, Set<Long>>() shouldBe mapOf(2L to setOf(5L), 1L to emptySet<Long>())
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
    fun `stop takes it off for good, off the lists where that works, and Track brings it back`() = runBlocking<Unit> {
        yes(2, 1)
        world.loggedIn.value = listOf(world.aniList, world.mal)
        world.has(world.manga(1, AniList to "5", MyAnimeList to "6"))
        read()
        world.broken += 1
        auto.stop(page(), isOffLists = true) shouldBe listOf(1L)
        world.linked().shouldBeEmpty()
        world.lists.toMap<Long, Set<Long>>() shouldBe mapOf(2L to emptySet<Long>(), 1L to setOf(6L))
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
