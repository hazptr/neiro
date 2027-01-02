package neiro.track

import androidx.lifecycle.viewModelScope
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import neiro.network.Refused
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import tachiyomi.domain.manga.model.MangaCover
import tachiyomi.domain.manga.model.MangaTracker.AniList
import tachiyomi.domain.manga.model.MangaTracker.MyAnimeList
import java.io.IOException
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** The page about a scan while one runs, after it, and what its buttons do. */
@Timeout(60)
class TrackPageTest {

    private val world = TrackingWorld(Dispatchers.Unconfined)
    private val models = ArrayList<TrackPageModel>()

    @BeforeEach
    fun setUp() = Dispatchers.setMain(Dispatchers.Unconfined)

    @AfterEach
    fun tearDown() {
        runBlocking { models.forEach { it.viewModelScope.coroutineContext.job.cancelAndJoin() } }
        world.close()
        Dispatchers.resetMain()
    }

    private fun model() = TrackPageModel(world.scan, world.app, TimeZone.UTC, {
        "Source $it"
    }, dispatcher = Dispatchers.Unconfined).also {
        models +=
            it
    }

    private fun TrackList.rows() = items.filterIsInstance<TrackItem.Row>()

    private fun TrackPageState.rows(tab: TrackTab) = lists.find { it.tab == tab }?.rows().orEmpty()

    private fun TrackPageState.tracked() = rows(TrackTab.TRACKED).map { it.series.id }

    private fun TrackPageState.missed() = rows(TrackTab.NOT_TRACKED).associate { it.series.id to (it.say to it.act) }

    /** The page once it [is] so. */
    private suspend fun TrackPageModel.until(what: String, isSo: (TrackPageState) -> Boolean): TrackPageState = try {
        withTimeout(10.seconds) { state.filterNotNull().first(isSo) }
    } catch (e: TimeoutCancellationException) {
        val now = state.value
        throw AssertionError("Never $what: ${now?.scan} ${now?.lists?.map { it.tab to it.items }}", e)
    }

    private fun yes(vararg trackers: Long, mangaBaka: Boolean = false) {
        world.said.setMangaBaka(mangaBaka)
        world.said.setLibrary(trackers.toList(), true)
    }

    private fun series(id: Long) = ScannedSeries(id, "$id", MangaCover(id, 9, true, null, null))

    private fun why(reason: NotTracked, of: String = "", words: String? = null) = Say.Why(reason, of, words)

    // The states

    @Test
    fun `while it runs the one whose turn it is stands on top, its logos lit one by one`() = runBlocking<Unit> {
        world.loggedIn.value = listOf(world.aniList, world.mal)
        world.has(world.manga(1, AniList to "11"), world.manga(2, AniList to "12"))
        val isAsked = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()
        world.byId = { _, id ->
            if (id == "12") {
                isAsked.complete(Unit)
                answer.await()
            }
            listOf(world.entry(aniList = id.toInt(), mal = id.toInt() + 10))
        }
        yes(2, 1, mangaBaka = true)
        val model = model()
        val work = CoroutineScope(Dispatchers.IO).async { world.scanAll() }
        isAsked.await()
        val running = model.until("on its way") { it.tracked() == listOf(2L, 1L) }
        running.scan shouldBe ScanState.Running(1, 2)
        // No day over what comes in now
        running.lists.single().items.first().let { it as TrackItem.Row }.say shouldBe Say.Tracking
        running.rows(TrackTab.TRACKED).last().run { on.values.toSet() to say } shouldBe
            (setOf(OnTracker.TRACKED) to null)

        answer.complete(Unit)
        work.await() shouldBe AutoTracking.Outcome.DONE
        val over = model.until("over") { page ->
            page.scan is ScanState.Over && page.rows(TrackTab.TRACKED).map { it.say } == listOf(null, null)
        }
        over.lists.single().items.first()::class shouldBe TrackItem.Day::class
        over.rows(TrackTab.TRACKED).map { it.act }.toSet() shouldBe setOf(Act.UNDO)
    }

    @Test
    fun `each reason has what helps`() = runBlocking<Unit> {
        world.loggedIn.value = listOf(world.aniList, world.mal)
        world.has(
            world.manga(1),
            world.manga(2, AniList to "12"),
            world.manga(3, MyAnimeList to "13"),
            world.manga(4, called = "Minato"),
            world.manga(5, called = "Sakura"),
        )
        world.byName = { name ->
            when (name) {
                "Harbour" -> listOf(5, 6).map { world.entry(aniList = it, id = it + 0L, called = name) }
                "Minato" -> listOf(world.entry(aniList = 14, called = name))
                else -> emptyList()
            }
        }
        world.bySource = { emptyMap() }
        world.refusing[2] = { Refused("Too many chapters") }
        yes(2, mangaBaka = true)
        world.scanAll()
        val page = model().until("known") { it.missed().size == 3 }
        page.missed() shouldBe mapOf(
            1L to (why(NotTracked.SEVERAL_MATCHES) to Act.CHOOSE),
            2L to (why(NotTracked.REFUSED, "AniList", "Too many chapters") to Act.RETRY),
            5L to (why(NotTracked.NO_MATCH) to Act.SEARCH),
        )
        page.rows(TrackTab.READY).map { it.series.id to it.on } shouldContainExactly
            listOf(3L to mapOf(1L to OnTracker.READY))
        page.rows(TrackTab.CHECK).map { it.series.id to it.match?.title } shouldContainExactly listOf(4L to "Minato")
        page.lists.map { it.tab } shouldContainExactly listOf(TrackTab.READY, TrackTab.CHECK, TrackTab.NOT_TRACKED)
        page.isWithoutMangaBaka.shouldBeFalse()
    }

    @Test
    fun `a source and a tracker that gave no answer are named, and a retry has it tracked`() = runBlocking<Unit> {
        world.has(world.manga(1))
        world.bySource = { throw IOException() }
        yes(2)
        world.scanAll()
        val model = model()
        val page = model.until("known") { it.missed().isNotEmpty() }
        page.missed() shouldBe mapOf(1L to (why(NotTracked.SOURCE_UNREACHED, "Source 9") to Act.RETRY))
        page.isWithoutMangaBaka.shouldBeTrue()

        world.bySource = { mapOf(AniList to "11") }
        model.retry(1)
        model.until("looked at again") { it.scan is ScanState.Running && it.missed().isEmpty() }
        world.scanned()
        model.until("tracked") { it.tracked() == listOf(1L) }
    }

    @Test
    fun `cancelled it keeps what is done, and before anything was it offers the scan`() = runBlocking<Unit> {
        world.has(world.manga(1, AniList to "11"))
        yes(2)
        val model = model()
        model.start()
        // The list is there from the start
        model.until("begun") { it.scan is ScanState.Running }.lists.map { it.tab to it.count } shouldContainExactly
            listOf(TrackTab.TRACKED to 0)
        model.cancel()
        model.until("as before") { it.scan == ScanState.None }.lists.size shouldBe 0

        world.scanAll()
        world.has(world.manga(2, AniList to "12"))
        model.start()
        model.cancel()
        // What was tracked before stays
        model.until("ended") { it.scan == ScanState.None }.tracked() shouldContainExactly listOf(1L)
    }

    @Test
    fun `with nothing new it still shows what is left`() = runBlocking<Unit> {
        world.has(world.manga(1))
        world.bySource = { emptyMap() }
        yes(2)
        world.scanAll()
        val page = model().until("known") { it.scan is ScanState.Over }
        page.scan shouldBe ScanState.Over(0, 0, 0)
        page.missed() shouldBe mapOf(1L to (why(NotTracked.NO_LINKS) to Act.SEARCH))
    }

    // Undo

    @Test
    fun `undone it goes to the other list, from where it can be tracked again`() = runBlocking<Unit> {
        world.has(world.manga(1, AniList to "11"))
        yes(2)
        world.scanAll()
        val model = model()
        model.until("known") { it.tracked() == listOf(1L) }
        model.undo(1)
        val page = model.until("undone") { it.missed().isNotEmpty() && it.tracked().isEmpty() }
        page.lists.map { it.tab } shouldContainExactly listOf(TrackTab.NOT_TRACKED)
        page.missed() shouldBe mapOf(1L to (why(NotTracked.REMOVED) to Act.TRACK))
        world.listed[2] shouldBe emptySet<Long>()

        model.track(1)
        model.until("in line") { it.missed()[1] == (Say.Queued to null) }
        world.isRunning.value = true
        model.until("being tracked") { it.missed()[1] == (Say.Tracking to null) }
        world.work()
        model.until("tracked") { it.tracked() == listOf(1L) && it.missed().isEmpty() }
    }

    @Test
    fun `an undo without an answer says which list it left`() = runBlocking<Unit> {
        world.has(world.manga(1, AniList to "11"))
        yes(2)
        world.scanAll()
        val model = model()
        model.until("known") { it.tracked() == listOf(1L) }
        world.broken += 2
        model.undo(1)
        model.notChanged.first() shouldContainExactly listOf("AniList")
        model.until("undone") { it.missed().keys == setOf(1L) }
    }

    @Test
    fun `what can't be found by its ids any more is to be searched for`() = runBlocking<Unit> {
        world.loggedIn.value = listOf(world.aniList)
        world.has(world.manga(1, MyAnimeList to "17"))
        yes(2, mangaBaka = true)
        world.byId = { _, _ -> listOf(world.entry(aniList = 11, mal = 17)) }
        world.scanAll()
        val model = model()
        model.until("known") { it.tracked() == listOf(1L) }
        model.undo(1)
        model.until("undone") { it.missed().isNotEmpty() }
        world.finder.forgetAnswer(world.series.value.getValue(1))
        world.byId = { _, _ -> emptyList() }
        model.track(1)
        world.work()
        model.until("not found") { it.missed()[1] == (why(NotTracked.NO_MATCH) to Act.SEARCH) }
    }

    @Test
    fun `what a tracker turns down when he has it tracked is said, and can be tried again`() = runBlocking<Unit> {
        world.has(world.manga(1, AniList to "11"))
        yes(2)
        world.scanAll()
        val model = model()
        model.until("known") { it.tracked() == listOf(1L) }
        model.undo(1)
        model.until("undone") { it.missed().isNotEmpty() }
        world.refusing[2] = { Refused("No") }
        model.track(1)
        world.work()
        model.until("refused") { it.missed()[1] == (why(NotTracked.REFUSED, "AniList") to Act.TRACK) }
        world.refusing.clear()
        model.track(1)
        world.work()
        model.until("tracked") { it.tracked() == listOf(1L) }
        // And that is forgotten
        model.undo(1)
        model.until("undone again") { it.missed()[1] == (why(NotTracked.REMOVED) to Act.TRACK) }
    }

    @Test
    fun `tracked again it only goes where he left it out, not where he logged in since`() = runBlocking<Unit> {
        world.has(world.manga(1, AniList to "11", MyAnimeList to "21"))
        world.said.setLibrary(listOf(2), false)
        world.finder.leaveOut(world.series.value.getValue(1), setOf(2))
        world.scanAll()
        val model = model()
        model.until("skipped") { it.missed()[1] == (why(NotTracked.SKIPPED) to Act.TRACK) }
        world.loggedIn.value += world.mal
        world.refusing[2] = { Refused("No") }
        model.track(1)
        world.work()
        model.until("refused") { it.missed()[1] == (why(NotTracked.REFUSED, "AniList") to Act.TRACK) }
        world.refusing.clear()
        model.track(1)
        world.work()
        world.linked() shouldBe mapOf(2L to 11L)
    }

    @Test
    fun `tracked again it stays private`() = runBlocking<Unit> {
        world.loggedIn.value = listOf(world.aniList, world.mal)
        world.has(world.manga(1, AniList to "11", MyAnimeList to "21"))
        world.said.setLibrary(listOf(1, 2), false)
        val manga = world.series.value.getValue(1)
        val _ = world.app.track(manga, Match.of(world.entry(aniList = 11)), isPrivate = true)
        world.work()
        world.auto.stop(manga, isOffLists = true)
        world.scanAll()
        val model = model()
        model.until("removed") { it.missed().keys == setOf(1L) }
        model.track(1)
        world.work()
        world.links.value.map { it.trackerId to it.private } shouldContainExactly listOf(2L to true)
    }

    // Choosing

    @Test
    fun `one he picks from the search lands in Tracked, and none of these stays`() = runBlocking<Unit> {
        world.has(world.manga(1), world.manga(2, called = "Minato"))
        world.bySource = { emptyMap() }
        world.byName = { name -> listOf(5, 6).map { world.entry(aniList = it, id = it + 0L, called = name) } }
        yes(2, mangaBaka = true)
        world.scanAll()
        val model = model()
        val page = model.until("known") { it.missed().size == 2 }
        suspend fun search(at: Long) {
            model.openSearch(page.rows(TrackTab.NOT_TRACKED).first { it.series.id == at })
            model.search.filterNotNull().first().manga.id shouldBe at
        }
        search(1)
        model.track(Match.of(world.entry(aniList = 5)), isPrivate = false) {}
        model.search.value shouldBe null
        model.picked.value shouldBe setOf(1L)
        world.work()
        search(2)
        model.noneOfThese()
        val after = model.until("both") { it.tracked() == listOf(1L) && it.missed()[2]?.second == Act.SEARCH }
        after.missed() shouldBe mapOf(2L to (why(NotTracked.NO_MATCH) to Act.SEARCH))
    }

    // Nothing moves under his finger

    @Test
    fun `while he holds the list nothing comes in, but what is there changes and counts`() = runBlocking<Unit> {
        world.has(world.manga(1, AniList to "11"), world.manga(2, AniList to "12"))
        yes(2)
        world.scanAll()
        val model = model()
        val before = model.until("known") { it.tracked().size == 2 }.tracked()
        model.hold(true)
        world.has(world.manga(3, AniList to "13"))
        world.scanAll()
        val held = model.until("counted") { it.lists.first().count == 3 }
        held.tracked() shouldBe before
        model.undo(1)
        model.until("closed up") { it.tracked() == listOf(2L) }
        model.hold(false)
        model.until("let in") { it.tracked().first() == 3L && it.tracked().size == 2 }
    }

    @Test
    fun `under Not tracked new ones come in at the end`() {
        fun missed(id: Long, reason: NotTracked) = ScanResults.Missed(series(id), reason)
        val lists = TrackLists(listOf(contractTracker(2)), TimeZone.UTC) { "AniList" }
        fun now(vararg missed: ScanResults.Missed) = TrackNow(
            scan = ScanState.Running(1, 9),
            results = ScanResults(emptyList(), emptyList(), emptyList(), missed.toList()),
            today = LocalDate(1970, 1, 3),
        )
        fun TrackList.ids() = rows().map { it.series.id }
        val before = lists.notTracked(
            now(missed(4, NotTracked.NO_MATCH), missed(5, NotTracked.NO_LINKS)),
            emptyList(),
        )
        before.ids() shouldContainExactly listOf(4L, 5L)
        val after = lists.notTracked(
            now(missed(3, NotTracked.NO_MATCH), missed(5, NotTracked.REMOVED)),
            before.rows(),
        )
        after.ids() shouldContainExactly listOf(5L, 3L)
        after.rows().first().act shouldBe Act.TRACK
    }

    @Test
    fun `a day is said once, also over rows that stay where they were`() {
        val day = 86_400L
        fun one(id: Long, at: Long) = ScanResults.Tracked(
            series(id),
            mapOf(2L to OnTracker.TRACKED),
            Instant.fromEpochSeconds(at),
        )
        val lists = TrackLists(listOf(contractTracker(2)), TimeZone.UTC) { "AniList" }
        fun now(isHeld: Boolean, vararg all: ScanResults.Tracked) = TrackNow(
            scan = ScanState.Over(1, 0, 0),
            results = ScanResults(all.toList(), emptyList(), emptyList(), emptyList()),
            today = LocalDate(1970, 1, 3),
            isHeld = isHeld,
        )
        val before = lists.tracked(now(false, one(1, 2 * day), one(2, day), one(3, day - 5)), emptyList())
        before.items.count { it is TrackItem.Day } shouldBe 3
        // The last one was put on another tracker just now
        val held = lists.tracked(now(true, one(3, 2 * day + 9), one(1, 2 * day), one(2, day)), before.rows())
        held.items.map { (it as? TrackItem.Row)?.series?.id } shouldContainExactly listOf(null, 1L, null, 2L, null, 3L)
        held.items.filterIsInstance<TrackItem.Day>().distinct().size shouldBe 3
        lists.tracked(now(false, one(3, 2 * day + 9), one(1, 2 * day), one(2, day)), held.rows())
            .items.count { it is TrackItem.Day } shouldBe 2
    }

    @Test
    fun `what went most wrong is said of a tracked one`() {
        val lists = TrackLists(listOf<Long>(2, 1, 4).map(::contractTracker), TimeZone.UTC) { "T$it" }
        fun say(vararg on: Pair<Long, OnTracker>) = lists.tracked(
            TrackNow(
                scan = ScanState.None,
                results = ScanResults(
                    listOf(
                        ScanResults.Tracked(
                            series(1),
                            mapOf(*on),
                            Instant.fromEpochSeconds(1),
                        ),
                    ),
                    emptyList(),
                    emptyList(),
                    emptyList(),
                ),
                today = LocalDate(1970, 1, 1),
            ),
            emptyList(),
        ).rows().single().let { it.on.keys.toList() to it.say }
        say(2L to OnTracker.TRACKED) shouldBe (listOf(2L) to null)
        say(4L to OnTracker.MISSING, 2L to OnTracker.TRACKED, 1L to OnTracker.MISSING) shouldBe
            (listOf(2L, 1L, 4L) to Say.Missing("T1, T4"))
        say(1L to OnTracker.LOGGED_OUT, 2L to OnTracker.TRACKED, 4L to OnTracker.MISSING) shouldBe
            (listOf(2L, 1L, 4L) to why(NotTracked.LOGGED_OUT, "T1"))
    }
}
