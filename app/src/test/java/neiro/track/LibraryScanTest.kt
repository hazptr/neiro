package neiro.track

import eu.kanade.tachiyomi.network.HttpException
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.mockk.clearAllMocks
import io.mockk.coEvery
import io.mockk.every
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import neiro.library.HiddenSeries
import neiro.library.SeriesKey
import neiro.network.CheckNeeded
import neiro.network.Refused
import neiro.series.SeriesSettings
import neiro.series.StoredSet
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.MangaTracker
import tachiyomi.domain.manga.model.MangaTracker.AniList
import tachiyomi.domain.manga.model.MangaTracker.Kitsu
import tachiyomi.domain.manga.model.MangaTracker.MangaBaka
import tachiyomi.domain.manga.model.MangaTracker.MyAnimeList
import tachiyomi.domain.manga.model.MangaTracker.Shikimori
import java.io.IOException
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant
import kotlin.time.measureTime

/** A scan of the library: what it tracks, finds and gives up on, and what is said of it meanwhile. */
class LibraryScanTest {

    private val world = TrackingWorld(Dispatchers.Unconfined)
    private val auto = world.auto

    @AfterEach
    fun tearDown() = world.close()

    private fun yes(vararg trackers: Long, mangaBaka: Boolean = true) {
        world.said.setMangaBaka(mangaBaka)
        world.said.setLibrary(trackers.toList(), true)
    }

    private fun page(id: Long = 1) = world.series.value.getValue(id)

    private suspend fun state() = world.scan.state.first()

    private suspend fun news() = world.scan.news.first()?.state

    private suspend fun results(): ScanResults {
        world.storeLinks()
        return world.scan.results.first()
    }

    private suspend fun reasons() = results().notTracked.associate { it.series.id to it.reason }

    /** Seven, of which 5 isn't started and 6 is tracked; MangaBaka knows an AniList entry for 2 and none for 3. */
    private fun library() {
        world.has(
            world.manga(1, AniList to "11"),
            world.manga(2, MyAnimeList to "12"),
            world.manga(3, Kitsu to "13"),
            world.manga(4, called = "Minato"),
            world.manga(5, AniList to "15"),
            world.manga(6, AniList to "16"),
            world.manga(7, Shikimori to "17", called = "Sakura"),
        )
        world.unread += 5
        world.links.value = listOf(world.link(6, 2, 16))
        world.byId =
            { site, id -> if (site == Kitsu) emptyList() else listOf(world.entry(id.toInt() + 10, id.toInt())) }
        world.byName = { name ->
            if (name == "Minato") listOf(world.entry(aniList = 14, called = name)) else emptyList()
        }
        world.bySource = { emptyMap() }
    }

    // What comes of a series

    @Test
    fun `ids are tracked at once, a match by title is to be checked, and each of the others says why not`() =
        runBlocking<Unit> {
            library()
            yes(2)
            state() shouldBe ScanState.None
            world.scan.start()
            state() shouldBe ScanState.Running(0, 5)
            world.scanned() shouldBe AutoTracking.Outcome.DONE
            state() shouldBe ScanState.Over(tracked = 2, ready = 0, toCheck = 1)

            world.links.value.map { it.mangaId to it.remoteId } shouldContainExactlyInAnyOrder
                listOf(1L to 11L, 2L to 22L, 6L to 16L)
            val results = results()
            results.tracked.map { it.series.id }.toSet() shouldBe setOf(1L, 2L)
            results.toCheck.map { it.series.id to it.match.ids[AniList] } shouldContainExactly listOf(4L to "14")
            reasons() shouldBe mapOf(3L to NotTracked.NO_MATCH, 7L to NotTracked.NO_MATCH)
            world.scans.made(1).single().basis shouldBe Basis.SOURCE
            world.scans.made(2).single().basis shouldBe Basis.MANGABAKA
            // Never by its title alone
            world.linked(4).shouldBeEmpty()
            world.listed[2] shouldBe setOf(11L, 22L)
        }

    @Test
    fun `without a tick nothing goes on a list, and what could is ready`() = runBlocking<Unit> {
        library()
        yes(mangaBaka = true)
        world.scanAll()
        state() shouldBe ScanState.Over(tracked = 0, ready = 2, toCheck = 1)
        results().ready.map { it.series.id to it.trackerIds } shouldContainExactlyInAnyOrder
            listOf(1L to listOf(2L), 2L to listOf(2L))
        world.lists.shouldBeEmpty()
        world.links.value.size shouldBe 1
    }

    @Test
    fun `where one tracker is ticked and one isn't a series is tracked and ready`() = runBlocking<Unit> {
        world.loggedIn.value = listOf(world.aniList, world.mal)
        world.has(world.manga(1, AniList to "11", MyAnimeList to "12"))
        yes(2)
        world.scanAll()
        world.linked() shouldBe mapOf(2L to 11L)
        state() shouldBe ScanState.Over(tracked = 1, ready = 1, toCheck = 0)
        results().tracked.single().trackers shouldBe mapOf(2L to OnTracker.TRACKED)
        results().ready.single().trackerIds shouldBe listOf(1L)
    }

    @Test
    fun `a tracker without the entry is said beside those that have it`() = runBlocking<Unit> {
        world.loggedIn.value = listOf(world.aniList, world.mal)
        world.has(world.manga(1, AniList to "11"))
        world.byId = { _, _ -> listOf(world.entry(aniList = 11)) }
        yes(2, 1)
        world.scanAll()
        results().tracked.single().trackers shouldBe mapOf(2L to OnTracker.TRACKED, 1L to OnTracker.MISSING)
    }

    /** Series linked by hand to MangaBaka's entries 91, 92 and so on, whose ids elsewhere are the same; no source names any. */
    private fun linkedByHand(count: Long) {
        world.loggedIn.value = listOf(world.aniList, world.mal)
        world.bySource = { emptyMap() }
        world.has(*(1..count).map { world.manga(it) }.toTypedArray())
        world.links.value = (1..count).map { world.link(it, 11, 90 + it) }
        world.byId = { _, id -> listOf(world.entry(aniList = id.toInt(), mal = id.toInt(), id = id.toLong())) }
    }

    @Test
    fun `an entry he linked leads to the others, and undo takes back only those`() = runBlocking<Unit> {
        linkedByHand(2)
        yes(2, 1)
        // One that is read doesn't wait for a scan
        world.read(2)
        world.work()
        world.linked(2) shouldBe mapOf(11L to 92L, 2L to 92L, 1L to 92L)
        world.linked(1) shouldBe mapOf(11L to 91L)

        world.scanAll()
        world.linked(1) shouldBe mapOf(11L to 91L, 2L to 91L, 1L to 91L)
        results().tracked.map { it.series.id }.toSet() shouldBe setOf(1L, 2L)
        world.scan.undo(1).shouldBeEmpty()
        world.linked(1) shouldBe mapOf(11L to 91L)
        world.listed shouldBe mapOf(2L to setOf(92L), 1L to setOf(92L))
    }

    @Test
    fun `linked by hand it still stays off a tracker he took it off or skipped`() = runBlocking<Unit> {
        linkedByHand(3)
        world.links.value += world.link(1, 1, 91)
        world.begun { auto.onUnlinked(1, 1) }
        world.links.value = world.links.value.filterNot { it.trackerId == 1L }
        world.wishes.leaveOut(page(2), setOf(2))
        yes(2, 1)
        world.scanAll()
        world.read(1, 2, 3)
        world.work()
        world.linked(1) shouldBe mapOf(11L to 91L, 2L to 91L)
        world.linked(2) shouldBe mapOf(11L to 92L, 1L to 92L)
        world.linked(3) shouldBe mapOf(11L to 93L, 2L to 93L, 1L to 93L)
    }

    @Test
    fun `linked by hand nothing is asked of it while it is locked or in incognito`() = runBlocking<Unit> {
        linkedByHand(2)
        yes(2, 1)
        world.incognito.value = true
        world.scanAll()
        world.read(1, 2)
        world.work()
        world.asked.shouldBeEmpty()
        world.incognito.value = false
        HiddenSeries.publish(hidden = emptySet(), locked = setOf(1))
        world.scanAll()
        world.asked shouldContainExactly listOf("MangaBaka 92")
        world.linked(1) shouldBe mapOf(11L to 91L)
        world.linked(2) shouldBe mapOf(11L to 92L, 2L to 92L, 1L to 92L)
    }

    @Test
    fun `where an entry has only the name of the series, what it leads to is his to pick`() = runBlocking<Unit> {
        linkedByHand(3)
        world.proofs.add(page(1), 11, 91, Proof.NAME)
        world.proofs.add(page(2), 11, 92, Proof.NAME_AND_AUTHOR)
        // As the app kept it before it said how
        world.settings.set(SeriesKey.of(page(3)), LinkProofs.TRACKERS_MATCHED, """["11:93"]""")
        yes(2, 1)
        world.scanAll()
        world.read(1, 2, 3)
        world.work()
        world.tries.shouldBeEmpty()
        results().ready.map { Triple(it.series.id, it.trackerIds.toSet(), it.isUnsure) } shouldContainExactly
            listOf(1L, 2L, 3L).map { Triple(it, setOf(1L, 2L), true) }
        // He says that it is
        world.app.trackReady(mapOf(1L to setOf(2L)), isPrivate = false).shouldBeEmpty()
        world.work()
        world.linked(1) shouldBe mapOf(11L to 91L, 2L to 91L)
        world.proofs.of(page(1), world.links.value.filter { it.mangaId == 1L })[2] shouldBe Proof.HIS
    }

    @Test
    fun `of two with its name the one by its author is to check, and nothing is tracked by it`() = runBlocking<Unit> {
        world.has(world.manga(1).copy(author = "Aki Ito"))
        world.sql(
            """
            INSERT INTO chapter(manga_id, remote_url, remote_name, remote_scanlators, remote_order, remote_number,
                remote_memo, remote_content_access, remote_stats, remote_has_music, user_read, user_bookmark,
                user_last_page_read, state_date_fetch)
            VALUES (1, '/c', 'Chapter', '[]', 0, '40', x'', 0, '{}', 0, 0, 0, 0, 0)
            """,
        )
        world.bySource = { emptyMap() }
        fun named(id: Int, by: String) = world.entry(aniList = id, id = id + 0L)
            .copy(authors = listOf(by), totalChapters = JsonPrimitive("41"))
        world.byName = { listOf(named(11, "Mori Ren"), named(12, "Ito Aki")) }
        yes(2)
        world.scanAll()
        results().toCheck.single().match.ids[AniList] shouldBe "12"
        state() shouldBe ScanState.Over(0, 0, toCheck = 1)
        world.tries.shouldBeEmpty()
    }

    @Test
    fun `linked by hand it goes nowhere where its ids are of two series`() = runBlocking<Unit> {
        linkedByHand(3)
        // The second is another one to its source, the third to MangaBaka
        world.has(world.manga(2, MangaBaka to "82"))
        world.links.value += world.link(3, 2, 83)
        yes(2, 1)
        repeat(2) {
            world.scanAll()
            world.read(1, 2, 3)
            world.work()
            world.reopen()
        }
        world.linked(1) shouldBe mapOf(11L to 91L, 2L to 91L, 1L to 91L)
        world.linked(2) shouldBe mapOf(11L to 92L)
        world.linked(3) shouldBe mapOf(11L to 93L, 2L to 83L)
        // And that is known from then on
        world.asked.sorted() shouldContainExactly listOf("MangaBaka 91", "MangaBaka 93")
        world.tries shouldContainExactlyInAnyOrder listOf(2L, 1L)
    }

    @Test
    fun `an entry he made private on the site since keeps the others private, or off`() = runBlocking<Unit> {
        linkedByHand(0)
        world.loggedIn.value = listOf(world.aniList, world.mal, world.shikimori)
        world.byId = { _, id -> listOf(world.entry(aniList = id.toInt(), mal = id.toInt(), shikimori = id.toInt())) }
        // His source names one of the others of the first
        world.has(world.manga(1, MyAnimeList to "91"), world.manga(2), world.manga(3))
        world.links.value = (1L..3).map { world.link(it, 2, 90 + it) }
        world.onList(2, 91) { private = true }
        world.onList(2, 92) { private = true }
        world.onList(2, 93)
        yes(2, 1, 4)
        world.scanAll()
        world.linked(1) shouldBe mapOf(2L to 91L)
        world.linked(2) shouldBe mapOf(2L to 92L)
        world.linked(3) shouldBe mapOf(2L to 93L, 1L to 93L, 4L to 93L)
        world.links.value.filter { it.private }.map { it.mangaId } shouldContainExactlyInAnyOrder listOf(1L, 2L)
        // Once for each, however many are added
        world.reads.count { it == 2L } shouldBe 3
        world.read(1, 2, 3)
        world.work()
        world.reads.count { it == 2L } shouldBe 3
    }

    @Test
    fun `while the list it is linked on can't be read nothing is added, and that tracker is named`() =
        runBlocking<Unit> {
            linkedByHand(0)
            world.has(world.manga(1, MyAnimeList to "91"))
            world.links.value = listOf(world.link(1, 2, 91))
            world.onList(2, 91)
            world.broken += 2
            yes(2, 1)
            world.scanAll() shouldBe AutoTracking.Outcome.LATER
            state() shouldBe ScanState.Running(0, 1, ScanState.Wait.Site("AniList"))
            repeat(5) { world.scanned() }
            world.read(1)
            world.work()
            world.tries.shouldBeEmpty()
            world.linked(1) shouldBe mapOf(2L to 91L)

            world.broken.clear()
            world.read(1)
            world.work()
            world.linked(1) shouldBe mapOf(2L to 91L, 1L to 91L)
        }

    @Test
    fun `linked to an entry of MangaBaka's since merged into another it leads on by that one`() = runBlocking<Unit> {
        linkedByHand(1)
        world.links.value += world.link(1, 2, 12)
        world.byId = { _, _ -> listOf(world.entry(aniList = 12, mal = 22, id = 95)) }
        yes(2, 1)
        world.scanAll()
        world.linked(1) shouldBe mapOf(11L to 91L, 2L to 12L, 1L to 22L)
    }

    @Test
    fun `a link on MangaUpdates leads on by its number, which MangaBaka has in letters`() = runBlocking<Unit> {
        linkedByHand(0)
        world.has(world.manga(1))
        val stored = "pb8uwds".toLong(CatalogSite.BASE_36)
        world.links.value = listOf(world.link(1, 7, stored))
        val entry = world.entry(aniList = 12, mal = 22)
        val theirs = mapOf("manga_updates" to CatalogEntry.SourceId(JsonPrimitive("pb8uwds")))
        world.byId = { _, _ -> listOf(entry.copy(source = entry.source + theirs)) }
        yes(2, 1)
        world.scanAll()
        world.asked shouldContainExactly listOf("MangaUpdates $stored")
        world.linked(1) shouldBe mapOf(7L to stored, 2L to 12L, 1L to 22L)
    }

    @Test
    fun `linked only where MangaBaka doesn't know it, it leads nowhere and nothing is wrong`() = runBlocking<Unit> {
        linkedByHand(1)
        world.links.value = listOf(world.link(1, 5, 91))
        yes(2, 1)
        world.scanAll() shouldBe AutoTracking.Outcome.DONE
        world.asked.shouldBeEmpty()
        reasons().shouldBeEmpty()
        world.linked(1) shouldBe mapOf(5L to 91L)
    }

    @Test
    fun `several of its name, a refusal and none of these are told apart`() = runBlocking<Unit> {
        world.has(
            world.manga(1),
            world.manga(2, AniList to "12"),
            world.manga(3, called = "Minato"),
        )
        world.byName = { name -> listOf(5, 6).map { world.entry(aniList = it, id = it + 0L, called = name) } }
        world.refusing[2] = { Refused("Too many chapters") }
        world.settings.set(
            SeriesKey.of(page(3)),
            SeriesSettings.TRACKING_ASKED,
            StoredSet.encode(setOf("none")),
        )
        yes(2)
        world.scanAll()
        reasons() shouldBe
            mapOf(1L to NotTracked.SEVERAL_MATCHES, 2L to NotTracked.REFUSED, 3L to NotTracked.NO_MATCH)
        results().notTracked.first { it.series.id == 2L }.run { trackerId to words } shouldBe
            (2L to "Too many chapters")
        world.asked shouldContainExactly listOf("Harbour")
    }

    @Test
    fun `without MangaBaka it isn't asked, and those without links say so`() = runBlocking<Unit> {
        library()
        yes(2, mangaBaka = false)
        world.scanAll()
        world.asked.shouldBeEmpty()
        world.linked(1) shouldBe mapOf(2L to 11L)
        reasons().values.toSet() shouldBe setOf(NotTracked.NO_LINKS)
        reasons().keys shouldBe setOf(2L, 3L, 4L, 7L)
    }

    @Test
    fun `sources name what they weren't asked for, and it is followed`() = runBlocking<Unit> {
        world.has(world.manga(1), world.manga(2, called = "Minato"), world.manga(3, AniList to "13"))
        world.bySource = { id -> if (id == 1L) mapOf(AniList to "11") else emptyMap() }
        yes(2, mangaBaka = false)
        world.scanAll()
        world.sourcesAsked shouldContainExactlyInAnyOrder listOf(1L, 2L)
        world.linked(1) shouldBe mapOf(2L to 11L)
        reasons() shouldBe mapOf(2L to NotTracked.NO_LINKS)
        // Once for all
        world.scanAll()
        world.sourcesAsked.size shouldBe 2
    }

    @Test
    fun `what the user took off, locked or keeps in incognito isn't scanned`() = runBlocking<Unit> {
        library()
        yes(2)
        auto.stop(page(1), isOffLists = false).shouldBeEmpty()
        HiddenSeries.publish(hidden = emptySet(), locked = setOf(2))
        world.scanAll()
        // Neither counts, and only the first is named
        state() shouldBe ScanState.Over(tracked = 0, ready = 0, toCheck = 1)
        reasons()[1] shouldBe NotTracked.REMOVED
        (2L in reasons()).shouldBeFalse()
        world.linked(1).shouldBeEmpty()
        world.linked(2).shouldBeEmpty()

        world.incognito.value = true
        world.scanAll()
        state() shouldBe ScanState.Over(tracked = 0, ready = 0, toCheck = 0)
    }

    @Test
    fun `incognito or a lock that comes meanwhile stops it for the series, without a word`() = runBlocking<Unit> {
        library()
        yes(2)
        world.scan.start()
        world.incognito.value = true
        world.scanned() shouldBe AutoTracking.Outcome.DONE
        world.asked.shouldBeEmpty()
        world.links.value.map { it.mangaId } shouldBe listOf(6L)
        reasons().shouldBeEmpty()
    }

    @Test
    fun `a series locked after the scan is gone from its lists`() = runBlocking<Unit> {
        library()
        yes(2)
        world.scanAll()
        HiddenSeries.publish(hidden = emptySet(), locked = (1L..7L).toSet())
        results().run { tracked + ready + toCheck + notTracked }.shouldBeEmpty()
        news() shouldBe ScanState.Over(tracked = 0, ready = 0, toCheck = 0)
        world.scan.news.first()!!.cover shouldBe null
    }

    // Again

    @Test
    fun `a second scan asks nobody what is known`() = runBlocking<Unit> {
        world.loggedIn.value = listOf(world.aniList, world.mal)
        library()
        yes(2)
        world.scanAll()
        val asked = world.asked.size
        val sources = world.sourcesAsked.size
        world.reopen()
        world.scanAll()
        world.asked.size shouldBe asked
        world.sourcesAsked.size shouldBe sources
        state() shouldBe ScanState.Over(tracked = 0, ready = 1, toCheck = 1)
        // What was tracked before can still be undone
        results().tracked.map { it.series.id }.toSet() shouldBe setOf(1L, 2L)
    }

    @Test
    fun `it says when there is nothing new, but not to an answer that finds nothing`() = runBlocking<Unit> {
        world.said.setMangaBaka(false)
        world.scan.trackLibrary(listOf(2), true)
        world.isScanWaiting.shouldBeFalse()
        news() shouldBe null
        world.scan.start()
        news() shouldBe ScanState.Over(0, 0, 0)
        world.scan.seen()
        news() shouldBe null
    }

    @Test
    fun `a yes starts it, not now doesn't, nor one of two answers`() = runBlocking<Unit> {
        library()
        world.scan.matchWithMangaBaka(true)
        world.isScanWaiting.shouldBeFalse()
        world.scan.trackLibrary(listOf(2), false)
        world.isScanWaiting.shouldBeFalse()
        world.scan.trackLibrary(listOf(2), true)
        world.isScanWaiting.shouldBeTrue()
        world.scanned()
        world.scan.matchWithMangaBaka(false)
        world.isScanWaiting.shouldBeFalse()
        world.scan.matchWithMangaBaka(true)
        world.isScanWaiting.shouldBeTrue()
    }

    @Test
    fun `a new tick joins the scan that runs, and the same start changes nothing`() = runBlocking<Unit> {
        world.loggedIn.value = listOf(world.aniList, world.mal)
        world.has(*(1L..3L).map { world.manga(it, AniList to "1$it", MyAnimeList to "2$it") }.toTypedArray())
        yes(2, mangaBaka = false)
        world.scan.start()
        world.scanned(longest = -Duration.INFINITE) shouldBe AutoTracking.Outcome.LATER
        world.scan.start()
        state() shouldBe ScanState.Running(0, 3)
        world.scan.trackLibrary(listOf(1), true)
        world.scanned() shouldBe AutoTracking.Outcome.DONE
        world.links.value.size shouldBe 6
        state() shouldBe ScanState.Over(tracked = 3, ready = 0, toCheck = 0)
    }

    // Going on

    @Test
    fun `it goes on where it was after a time limit, a lost connection and a closed app`() = runBlocking<Unit> {
        library()
        yes(2)
        world.scan.start()
        val answers = world.byId
        world.byId = { _, _ ->
            world.isOnline = false
            throw IOException()
        }
        world.scanned() shouldBe AutoTracking.Outcome.LATER
        world.linked(1) shouldBe mapOf(2L to 11L)
        // Waiting is said, for as long as it takes, and never gives up
        repeat(9) { world.scanned() shouldBe AutoTracking.Outcome.LATER }
        val waits = ScanState.Running(1, 5, ScanState.Wait.Connection)
        state() shouldBe waits
        news() shouldBe waits

        world.reopen()
        world.isScanWaiting.shouldBeTrue()
        state() shouldBe waits
        world.isOnline = true
        world.byId = answers
        world.scanned() shouldBe AutoTracking.Outcome.DONE
        state() shouldBe ScanState.Over(tracked = 2, ready = 0, toCheck = 1)
        world.asked.count { it == "Minato" } shouldBe 1
    }

    @Test
    fun `the total never grows, whatever step it is at`() = runBlocking<Unit> {
        library()
        yes(2)
        world.scan.start()
        val seen = ArrayList<ScanState>()
        val byId = world.byId
        val byName = world.byName
        world.byId = { site, id -> byId(site, id).also { seen += state() } }
        world.byName = { name -> byName(name).also { seen += state() } }
        world.bySource = {
            seen += state()
            emptyMap()
        }
        world.scanned()
        seen.map { (it as ScanState.Running).total }.toSet() shouldBe setOf(5)
        seen.map { (it as ScanState.Running).done }.let { it shouldBe it.sorted() }
    }

    @Test
    fun `when MangaBaka wants to be left alone it says so and isn't given up`() = runBlocking<Unit> {
        world.has(world.manga(1, MyAnimeList to "12"), world.manga(2, AniList to "5"))
        world.byId = { _, _ -> throw HttpException(429) }
        world.restsFor = 1.hours
        yes(2)
        world.scan.start()
        repeat(9) { world.scanned() shouldBe AutoTracking.Outcome.LATER }
        world.scan.restsFor shouldBe 1.hours
        world.linked(2) shouldBe mapOf(2L to 5L)
        state() shouldBe ScanState.Running(1, 2, ScanState.Wait.Site(MANGABAKA))
        world.byId = { _, _ -> listOf(world.entry(aniList = 22, mal = 12)) }
        world.scanned() shouldBe AutoTracking.Outcome.DONE
        world.linked(1) shouldBe mapOf(2L to 22L)
    }

    @Test
    fun `a tracker that never answers is named, and given up while the rest is done`() = runBlocking<Unit> {
        world.loggedIn.value = listOf(world.aniList, world.mal)
        world.has(
            world.manga(1, MyAnimeList to "12"),
            world.manga(2, AniList to "5"),
            world.manga(3, called = "Minato"),
        )
        world.bySource = { emptyMap() }
        world.byName = { listOf(world.entry(aniList = 14, called = it)) }
        world.broken += 1
        yes(2, 1, mangaBaka = true)
        world.byId = { _, _ -> emptyList() }
        world.scan.start()
        world.scanned() shouldBe AutoTracking.Outcome.LATER
        state() shouldBe ScanState.Running(2, 3, ScanState.Wait.Site("MyAnimeList"))
        repeat(4) { world.scanned() shouldBe AutoTracking.Outcome.LATER }
        world.scanned() shouldBe AutoTracking.Outcome.FAILED
        state() shouldBe ScanState.Over(tracked = 1, ready = 0, toCheck = 1)
        results().notTracked.single().run { Triple(series.id, reason, trackerId) } shouldBe
            Triple(1, NotTracked.TRACKER_UNREACHED, 1)
        // Another scan tries it again
        world.broken.clear()
        world.scanAll()
        world.linked(1) shouldBe mapOf(1L to 12L)
    }

    @Test
    fun `a pass ends after five without an answer`() = runBlocking<Unit> {
        world.has(*(1L..20L).map { world.manga(it, MyAnimeList to "$it") }.toTypedArray())
        world.byId = { _, _ -> throw IOException() }
        yes(2)
        world.scanAll() shouldBe AutoTracking.Outcome.LATER
        world.asked.size shouldBe 5
        // Others the next time
        world.scanned()
        world.asked.toSet().size shouldBe 10
    }

    @Test
    fun `a tracker logged out is named, holds nothing up, and goes on after a new login`() = runBlocking<Unit> {
        world.loggedIn.value = listOf(world.mal, world.aniList)
        world.has(world.manga(1, AniList to "11"), world.manga(2, AniList to "12", MyAnimeList to "22"))
        world.trackPreferences.setCredentials(world.aniList, "me", "one")
        world.refusing[2] = { HttpException(401) }
        yes(2, 1, mangaBaka = false)
        world.scanAll() shouldBe AutoTracking.Outcome.DONE
        world.tries.count { it == 2L } shouldBe 1
        results().notTracked.single().run { reason to trackerId } shouldBe (NotTracked.LOGGED_OUT to 2L)
        results().tracked.single().trackers shouldBe mapOf(1L to OnTracker.TRACKED, 2L to OnTracker.LOGGED_OUT)

        world.isScanWaiting.shouldBeFalse()
        world.refusing.clear()
        world.trackPreferences.trackToken(world.aniList).set("new")
        world.isScanWaiting.shouldBeTrue()
        world.scanned() shouldBe AutoTracking.Outcome.DONE
        world.links.value.size shouldBe 3
        reasons().shouldBeEmpty()
    }

    // Stopping it

    @Test
    fun `cancelled it keeps what is done, says nothing more, and starts anew`() = runBlocking<Unit> {
        library()
        yes(2)
        world.scan.start()
        val isAsked = CompletableDeferred<Unit>()
        val byId = world.byId
        world.byId = { _, _ ->
            isAsked.complete(Unit)
            awaitCancellation()
        }
        val work = CoroutineScope(Dispatchers.IO).launch { val _ = world.scanned() }
        isAsked.await()
        world.scan.cancel()
        work.cancelAndJoin()
        news() shouldBe null
        state() shouldBe ScanState.Over(tracked = 1, ready = 0, toCheck = 0)
        world.reopen()
        world.isScanWaiting.shouldBeFalse()

        world.byId = byId
        world.scan.start()
        state() shouldBe ScanState.Running(0, 4)
        world.scanned()
        state() shouldBe ScanState.Over(tracked = 1, ready = 0, toCheck = 1)
    }

    @Test
    fun `cancelled before anything came of it, it is as if there was none`() = runBlocking<Unit> {
        library()
        yes(2)
        world.scan.start()
        world.scan.cancel()
        state() shouldBe ScanState.None
        news() shouldBe null
    }

    // What is found outside a scan

    @Test
    fun `later finds are kept and undone like the others, and no line says a word of them`() = runBlocking<Unit> {
        library()
        yes(2)
        // MangaBaka is asked for this one
        auto.onNewId(2)
        auto.lineUpNew()
        world.isWorkWaiting.shouldBeTrue()
        news() shouldBe null
        world.work()
        news() shouldBe null
        state() shouldBe ScanState.None
        world.linked(2) shouldBe mapOf(2L to 22L)
        results().tracked.map { it.series.id } shouldContainExactly listOf(2L)
        world.scan.undo(2).shouldBeEmpty()
        world.linked(2).shouldBeEmpty()
    }

    @Test
    fun `an id that comes while the scan has the series is left to the scan`() = runBlocking<Unit> {
        library()
        yes(2)
        world.scan.start()
        auto.onNewId(2)
        auto.lineUpNew()
        world.isWorkWaiting.shouldBeFalse()
    }

    @Test
    fun `what he tracks himself isn't named`() = runBlocking<Unit> {
        world.has(world.manga(1, AniList to "11"), world.manga(2))
        auto.trackByIds(page(1))
        auto.track(2, listOf(Pick(2, "12")))
        world.work()
        world.links.value.size shouldBe 2
        results().tracked.shouldBeEmpty()
    }

    // What he changes while it runs

    @Test
    fun `a tracker he unticks while its series waits for MangaBaka gets nothing`() = runBlocking<Unit> {
        world.loggedIn.value = listOf(world.aniList, world.mal)
        world.has(world.manga(1, AniList to "11"))
        yes(1, 2)
        world.byId = { _, _ ->
            world.scan.trackLibrary(listOf(1), false)
            listOf(world.entry(aniList = 11, mal = 21))
        }
        world.scanAll()
        world.linked() shouldBe mapOf(2L to 11L)
        // Nor is it said to be missing there
        results().tracked.single().trackers shouldBe mapOf(2L to OnTracker.TRACKED)
    }

    @Test
    fun `nor does one that is read`() = runBlocking<Unit> {
        world.loggedIn.value = listOf(world.aniList, world.mal)
        world.has(world.manga(1, AniList to "11"))
        yes(1, 2)
        world.byId = { _, _ ->
            world.scan.trackLibrary(listOf(1), false)
            listOf(world.entry(aniList = 11, mal = 21))
        }
        auto.onRead(1)
        world.work() shouldBe AutoTracking.Outcome.DONE
        world.linked() shouldBe mapOf(2L to 11L)
    }

    @Test
    fun `a series marked as unread while it is scanned doesn't keep the scan going`() = runBlocking<Unit> {
        world.loggedIn.value = listOf(world.shikimori)
        world.has(world.manga(1, Shikimori to "31"))
        yes(4)
        world.begun { world.scan.start() }
        world.unread += 1
        world.scanned() shouldBe AutoTracking.Outcome.DONE
        state() shouldBe ScanState.Over(0, 0, 0)
    }

    @Test
    fun `the number to check is what the page has, also once an answer is too old`() = runBlocking<Unit> {
        world.has(world.manga(1))
        world.bySource = { emptyMap() }
        world.byName = { listOf(world.entry(aniList = 11, called = it)) }
        yes(2)
        world.scanAll()
        state() shouldBe ScanState.Over(0, 0, toCheck = 1)
        world.sql("UPDATE neiro_title_match SET at = ?", (Clock.System.now() - 31.days).toEpochMilliseconds())
        // A page asks about another
        world.has(world.manga(2, called = "Minato"))
        val _ = world.identity.byName(page(2))
        results().toCheck.shouldBeEmpty()
        state() shouldBe ScanState.Over(0, 0, toCheck = 0)
    }

    @Test
    fun `the line has no cover of a series in incognito since`() = runBlocking<Unit> {
        world.has(world.manga(1, AniList to "11"))
        yes(2)
        world.scanAll()
        world.scan.news.first()?.cover?.mangaId shouldBe 1L
        world.incognito.value = true
        world.scan.news.first()?.cover shouldBe null
        results().tracked.shouldBeEmpty()
        world.incognito.value = false
        results().tracked.size shouldBe 1
    }

    // Undo

    @Test
    fun `undo takes a new entry off the list and leaves one that was there as he has it`() = runBlocking<Unit> {
        world.loggedIn.value = listOf(world.aniList, world.mal)
        world.has(world.manga(1, AniList to "11", MyAnimeList to "12"))
        world.onList(1, 12) {
            status = 2
            last_chapter_read = 40.0
        }
        yes(2, 1, mangaBaka = false)
        world.scanAll()
        world.linked() shouldBe mapOf(2L to 11L, 1L to 12L)
        // Lowered on the site since
        world.onList(1, 12) {
            status = 1
            last_chapter_read = 38.0
        }
        world.scan.undo(1).shouldBeEmpty()
        world.linked().shouldBeEmpty()
        world.listed[2] shouldBe emptySet<Long>()
        world.lists[1]!!.getValue(12).run { status to last_chapter_read } shouldBe (1L to 38.0)
        reasons() shouldBe mapOf(1L to NotTracked.REMOVED)
        state() shouldBe ScanState.Over(tracked = 0, ready = 0, toCheck = 0)

        // Nor by a later scan
        world.scanAll()
        auto.onRead(1)
        world.work()
        world.linked().shouldBeEmpty()
    }

    @Test
    fun `undo leaves a new entry on the list where he has read on since`() = runBlocking<Unit> {
        world.has(world.manga(1, AniList to "11"), world.manga(2, AniList to "12"))
        world.readTo += mapOf(1L to 40.0, 2L to 40.0)
        yes(2, mangaBaka = false)
        world.scanAll()
        world.scans.made(1).map { it.added?.place } shouldBe listOf(40.0)
        world.onList(2, 12) { last_chapter_read = 41.0 }
        // Not on the list yet
        world.readTo[1] = 41.0
        world.scan.undo(1) shouldBe listOf(2L)
        world.scan.undo(2) shouldBe listOf(2L)
        world.links.value.shouldBeEmpty()
        world.listed[2] shouldBe setOf(11L, 12L)
        reasons() shouldBe mapOf(1L to NotTracked.REMOVED, 2L to NotTracked.REMOVED)
    }

    @Test
    fun `undo leaves a new entry on the list where he changed it since`() = runBlocking<Unit> {
        world.has(*(1L..4).map { world.manga(it, AniList to "1$it") }.toTypedArray())
        world.readTo += (1L..4).associateWith { 40.0 }
        yes(2, mangaBaka = false)
        world.scanAll()
        world.onList(2, 11) { status = 2 }
        world.onList(2, 12) { score = 8.0 }
        world.onList(2, 13) { last_chapter_read = 12.0 }
        (1L..4).flatMap { world.scan.undo(it) } shouldBe listOf(2L, 2L, 2L)
        world.links.value.shouldBeEmpty()
        world.listed[2] shouldBe setOf(11L, 12L, 13L)
    }

    @Test
    fun `undo leaves the list of another account alone`() = runBlocking<Unit> {
        world.logIn(world.aniList, "one")
        world.has(world.manga(1, AniList to "11"), world.manga(2, AniList to "12"))
        yes(2, mangaBaka = false)
        world.scanAll()
        // The same series is on that one's list too
        world.logIn(world.aniList, "two")
        world.scan.undo(1) shouldBe listOf(2L)
        world.linked(1).shouldBeEmpty()
        world.listed[2] shouldBe setOf(11L, 12L)
        // A new login of the first is no other
        world.logIn(world.aniList, "one")
        world.trackPreferences.trackPassword(world.aniList).set("another")
        world.scan.undo(2).shouldBeEmpty()
        world.listed[2] shouldBe setOf(11L)
    }

    @Test
    fun `trackers that name no user are told apart by the name they show`() = runBlocking<Unit> {
        world.trackPreferences.trackDisplayUsername(world.aniList).set("One")
        world.logIn(world.aniList, "user")
        world.has(world.manga(1, AniList to "11"))
        yes(2, mangaBaka = false)
        world.scanAll()
        world.trackPreferences.trackDisplayUsername(world.aniList).set("Two")
        world.scan.undo(1) shouldBe listOf(2L)
        world.listed[2] shouldBe setOf(11L)
    }

    @Test
    fun `what he tracked himself again isn't there to be undone`() = runBlocking<Unit> {
        world.has(world.manga(1, AniList to "11"), world.manga(2, AniList to "12"))
        yes(2, mangaBaka = false)
        listOf(1L, 2L).forEach { auto.onRead(it) }
        world.work()
        results().tracked.size shouldBe 2
        // Off all trackers, but on his list, and then on again: here, and in the tracker's own sheet
        listOf(1L, 2L).forEach { auto.stop(page(it), isOffLists = false) }
        auto.trackByIds(page(1))
        world.work()
        world.links.value += world.link(2, 2, 12)
        world.links.value.size shouldBe 2
        results().tracked.shouldBeEmpty()
    }

    @Test
    fun `one he tracked himself since is his, though its first link is only gone`() = runBlocking<Unit> {
        world.has(world.manga(1, AniList to "11"))
        yes(2, mangaBaka = false)
        world.scanAll()
        world.links.value = emptyList()
        auto.trackByIds(page())
        world.work()
        world.linked() shouldBe mapOf(2L to 11L)
        results().tracked.shouldBeEmpty()
    }

    @Test
    fun `a series that gave no answer is looked at once more, and only that one`() = runBlocking<Unit> {
        world.has(world.manga(1), world.manga(2))
        world.bySource = { throw IOException() }
        yes(2, mangaBaka = false)
        world.scanAll()
        reasons().values.toSet() shouldBe setOf(NotTracked.SOURCE_UNREACHED)
        world.bySource = { mapOf(AniList to "1$it") }
        world.sourcesAsked.clear()
        world.scan.retry(1)
        world.isScanWaiting.shouldBeTrue()
        state() shouldBe ScanState.Running(1, 2)
        world.scanned() shouldBe AutoTracking.Outcome.DONE
        world.sourcesAsked shouldContainExactly listOf(1L)
        world.linked(1) shouldBe mapOf(2L to 11L)
        reasons().keys shouldBe setOf(2L)
    }

    @Test
    fun `what he tracks of what a scan left to him can be undone like the rest`() = runBlocking<Unit> {
        library()
        yes(2, mangaBaka = false)
        world.scanAll()
        world.said.setMangaBaka(true)
        auto.track(4, listOf(Pick(2, "14", isMatched = true)))
        world.work()
        results().tracked.map { it.series.id }.toSet() shouldBe setOf(1L, 4L)
        world.scan.undo(4).shouldBeEmpty()
        reasons()[4] shouldBe NotTracked.REMOVED
        world.listed[2] shouldBe setOf(11L)
    }

    @Test
    fun `undo leaves what he linked himself, and says which list stays as it is`() = runBlocking<Unit> {
        world.loggedIn.value = listOf(world.aniList, world.mal)
        world.has(world.manga(1, AniList to "11", MyAnimeList to "12"))
        yes(2, mangaBaka = false)
        world.scanAll()
        world.links.value += world.link(1, 1, 12)
        world.broken += 2
        world.scan.undo(1) shouldBe listOf(2L)
        world.linked() shouldBe mapOf(1L to 12L)
        world.broken.clear()
        auto.onRead(1)
        world.work()
        world.linked() shouldBe mapOf(1L to 12L)
    }

    @Test
    fun `undone after a restart it is the same`() = runBlocking<Unit> {
        library()
        yes(2)
        world.scanAll()
        world.reopen()
        world.scan.undo(2)
        world.linked(2).shouldBeEmpty()
        world.listed[2] shouldBe setOf(11L)
    }

    // What the page shows

    @Test
    fun `the series whose turn it is stands on top, its trackers lit as they answer`() = runBlocking<Unit> {
        world.loggedIn.value = listOf(world.aniList, world.mal)
        world.has(world.manga(1, AniList to "11"), world.manga(2, AniList to "12"))
        world.lastRead[1] = Instant.fromEpochSeconds(2)
        world.lastRead[2] = Instant.fromEpochSeconds(1)
        var first: ScanResults? = null
        world.byId = { _, id ->
            if (id == "12") first = results()
            listOf(world.entry(aniList = id.toInt(), mal = id.toInt() + 10))
        }
        yes(2, 1)
        world.scanAll()
        first!!.tracked.map { Triple(it.series.id, it.isTracking, it.trackers) } shouldContainExactly listOf(
            Triple(2L, true, mapOf(2L to OnTracker.TRACKED, 1L to OnTracker.READY)),
            Triple(1L, false, mapOf(2L to OnTracker.TRACKED, 1L to OnTracker.TRACKED)),
        )
        results().tracked.none { it.isTracking }.shouldBeTrue()
        world.scan.news.first()!!.cover!!.mangaId shouldBe 2L
    }

    @Test
    fun `a thousand series take a few writes of the settings, and MangaBaka is asked once for each`() =
        runBlocking<Unit> {
            world.has(*(1L..1000L).map { world.manga(it, MyAnimeList to "$it") }.toTypedArray())
            world.byId = { _, id ->
                // Mocks keep every call with its stack, more than the heap holds
                if (id.toInt() % 100 == 0) clearAllMocks(answers = false, childMocks = false)
                if (id.toInt() % 2 == 0) emptyList() else listOf(world.entry(aniList = id.toInt() + 9000, id.toInt()))
            }
            yes(2)
            world.scan.start()
            val edits = world.preferences.edits
            val took = measureTime { world.scanned() shouldBe AutoTracking.Outcome.DONE }
            println("Scanning 1000 series: $took, ${world.preferences.edits - edits} writes")
            world.links.value.size shouldBe 500
            (world.preferences.edits - edits < 34).shouldBeTrue()
            state() shouldBe ScanState.Over(tracked = 500, ready = 0, toCheck = 0)
            world.asked.size shouldBe 1000
        }

    @Test
    fun `a tracker with a check for him doesn't keep the library off the others`() = runBlocking<Unit> {
        world.loggedIn.value = listOf(world.aniList, world.animePlanet)
        every { world.animePlanet.needsCheck } returns true
        coEvery { world.animePlanet.search(any()) } throws CheckNeeded("Check")
        world.has(
            *(1L..60L).map {
                world.manga(it, AniList to "${100 + it}", MangaTracker.AnimePlanet to "series-$it")
            }.toTypedArray(),
        )
        yes(2, AnimePlanet.ID)
        world.scanAll()
        world.listed[2].orEmpty().size shouldBe 60
        // What isn't on that one yet is still to come
        (state() as ScanState.Running).waitsFor shouldBe ScanState.Wait.Site("Anime-Planet")
    }
}
