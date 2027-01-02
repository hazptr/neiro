package neiro.track

import androidx.lifecycle.viewModelScope
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import neiro.library.HiddenSeries
import neiro.network.Refused
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import tachiyomi.domain.manga.model.MangaCover
import tachiyomi.domain.manga.model.MangaTracker.AniList
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TestTimeSource

/** What was found by title, until the user said whether it is the series. */
@Timeout(60)
class CheckTest {

    private val world = TrackingWorld(Dispatchers.Unconfined)
    private val models = ArrayList<TrackPageModel>()

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        world.loggedIn.value = listOf(world.aniList, world.mal)
        world.bySource = { emptyMap() }
        // Series 1 is 11 on AniList and 21 on MyAnimeList
        world.byName = { name ->
            val at = NAMES.indexOf(name) + 1
            listOf(world.entry(aniList = 10 + at, mal = 20 + at, id = at + 0L, called = name))
        }
        world.said.setMangaBaka(true)
    }

    @AfterEach
    fun tearDown() {
        runBlocking { models.forEach { it.viewModelScope.coroutineContext.job.cancelAndJoin() } }
        world.close()
        Dispatchers.resetMain()
    }

    private fun model(scan: LibraryScan = world.scan) = TrackPageModel(scan, world.app, TimeZone.UTC, {
        "Source $it"
    }, dispatcher = Dispatchers.Unconfined).also {
        models +=
            it
    }

    private fun TrackPageState.rows(tab: TrackTab) =
        lists.find { it.tab == tab }?.items.orEmpty().filterIsInstance<TrackItem.Row>()

    private fun TrackPageState.tracked() = rows(TrackTab.TRACKED).associate { it.series.id to it.say }

    private fun TrackPageModel.row(tab: TrackTab, id: Long) = state.value!!.rows(tab).single { it.series.id == id }

    private fun TrackPageState.toCheck() = rows(TrackTab.CHECK).map { it.series.id }

    private fun TrackPageState.missed() = rows(TrackTab.NOT_TRACKED).associate { it.series.id to (it.say to it.act) }

    private suspend fun TrackPageModel.until(what: String, isSo: (TrackPageState) -> Boolean): TrackPageState = try {
        withTimeout(10.seconds) { state.filterNotNull().first(isSo) }
    } catch (e: TimeoutCancellationException) {
        val now = state.value
        throw AssertionError("Never $what: ${now?.scan} ${now?.lists?.map { it.tab to it.items }}", e)
    }

    /** The page after a scan that found the first [count] series by title. */
    private suspend fun found(count: Int, vararg ticked: Long): TrackPageModel {
        if (ticked.isNotEmpty()) world.said.setLibrary(ticked.toList(), true)
        world.has(*(1..count).map { world.manga(it + 0L, called = NAMES[it - 1]) }.toTypedArray())
        world.scanAll()
        return model().also { it.until("found") { page -> page.toCheck().size == count } }
    }

    @Test
    fun `nothing is tracked by its title until he says so, ticked trackers or not`() = runBlocking<Unit> {
        val model = found(3, 1, 2)
        world.work()
        world.tries.shouldBeEmpty()

        model.tick(model.row(TrackTab.CHECK, 2), false)
        model.answer(setOf(1, 2))
        // At once, before anything is asked
        val page = model.until("answered") { it.toCheck() == listOf(3L) && it.missed().isNotEmpty() }
        page.tracked() shouldBe mapOf(1L to Say.Queued)
        page.rows(TrackTab.TRACKED).single().on shouldBe mapOf(1L to OnTracker.READY, 2L to OnTracker.READY)
        page.missed() shouldBe mapOf(2L to (Say.Why(NotTracked.NO_MATCH) to Act.SEARCH))
        model.choices.value.ticks shouldBe emptyMap()

        world.work()
        model.until("tracked") { it.tracked() == mapOf(1L to null) }.toCheck() shouldContainExactly listOf(3L)
        world.listed shouldBe mapOf(2L to setOf(11L), 1L to setOf(21L))

        // What isn't it is never brought up again
        world.scanAll()
        model.until("scanned again") { it.scan is ScanState.Over && it.toCheck() == listOf(3L) }.missed().keys shouldBe
            setOf(2L)
    }

    @Test
    fun `one that came without a tick waits for him, and only his own untick is a no`() = runBlocking<Unit> {
        val byName = world.byName
        // The second has another author there, and nobody knows how many chapters the third has
        world.byName = { name ->
            byName(name).map {
                when (name) {
                    NAMES[1] -> it.copy(authors = listOf("Mori Ren"))
                    NAMES[2] -> it.copy(totalChapters = null)
                    else -> it
                }
            }
        }
        val model = found(3)
        fun ticked() = model.state.value!!.rows(TrackTab.CHECK).filter { it.isTicked(model.choices.value) }
            .map { it.series.id }
        ticked() shouldBe listOf(1L)
        model.row(TrackTab.CHECK, 2).match!!.doubt shouldBe Doubt.AUTHOR
        model.answer(setOf(2))
        // It is only passed over, also after a new scan
        model.until("the next") { it.toCheck() == listOf(1L, 3L, 2L) }
        world.scanAll()
        model.until("scanned") { it.scan is ScanState.Over && it.toCheck() == listOf(1L, 3L, 2L) }
        // A tick he takes back leaves it as it came
        listOf(true, false).forEach { model.tick(model.row(TrackTab.CHECK, 3), it) }
        model.tick(model.row(TrackTab.CHECK, 1), false)
        model.answer(setOf(1, 3))
        model.until("one no") { it.toCheck() == listOf(2L, 3L) && it.missed().keys == setOf(1L) }
        val first = world.series.value.getValue(1)
        world.wishes.asked(first).isNot shouldBe setOf("1")
        world.wishes.asked(first).isGivenUp shouldBe false
        // What he ticks goes on his lists
        model.tick(model.row(TrackTab.CHECK, 2), true)
        model.answer(setOf(2))
        world.work()
        model.until("tracked") { it.tracked() == mapOf(2L to null) && it.toCheck() == listOf(3L) }
    }

    @Test
    fun `a second tap on what he settled does nothing`() = runBlocking<Unit> {
        val model = found(2)
        repeat(2) { model.answer(setOf(1)) }
        world.work()
        model.until("tracked") { it.tracked() == mapOf(1L to null) }.toCheck() shouldContainExactly listOf(2L)
        world.tries.size shouldBe 2
    }

    @Test
    fun `it goes where he didn't leave it out, and privately where he wants that`() = runBlocking<Unit> {
        val model = found(2)
        val (first, second) = listOf(1L, 2L).map { world.series.value.getValue(it) }
        world.wishes.leaveOut(first, setOf(1))
        world.wishes.keepPrivate(second)
        model.answer(setOf(1, 2))
        world.work()
        model.until("tracked") { it.tracked().size == 2 }
        world.links.value.map { Triple(it.mangaId, it.trackerId, it.private) } shouldContainExactly
            listOf(Triple(1L, 2L, false), Triple(2L, 2L, true))
    }

    @Test
    fun `what is in incognito since is gone, and isn't tracked by a tap on its way`() = runBlocking<Unit> {
        val model = found(1, 1, 2)
        world.incognito.value = true
        model.answer(setOf(1))
        world.work()
        model.until("gone") { it.lists.isEmpty() }.scan shouldBe ScanState.Over(0, 0, 0)
        world.tries.shouldBeEmpty()
        world.incognito.value = false
        model.until("back") { it.toCheck() == listOf(1L) }
    }

    /** The scan's numbers and what was found reach the page one after the other. */
    @Test
    fun `how the scan ended is never said apart from the lists`() = runBlocking<Unit> {
        val series = ScannedSeries(1, "Harbour", MangaCover(1, 9, true, null, null))
        val match = Match("1", "manga", null, "", mapOf(AniList to "11"))
        val nothing = ScanResults(emptyList(), emptyList(), emptyList(), emptyList())
        val one = nothing.copy(toCheck = listOf(ScanResults.ToCheck(series, match)))
        val state = MutableStateFlow<ScanState>(ScanState.Running(0, 1))
        val results = MutableStateFlow(nothing.copy(isOpen = true))
        val scan = mockk<LibraryScan> {
            every { this@mockk.state } returns state
            every { this@mockk.results } returns results
            every { view(any()) } returns flowOf(TrackView(listOf(TrackScope.Library), 0))
        }
        val model = model(scan)
        val said = ArrayList<Pair<ScanState, List<Long>>>()
        val reading = launch(Dispatchers.Unconfined) {
            model.state.filterNotNull().collect { said += it.scan to it.toCheck() }
        }
        model.until("running") { it.scan is ScanState.Running }
        // It ends, then it is in incognito and back, each time with the other one first
        state.value = ScanState.Over(0, 0, 1)
        results.value = one
        model.until("over") { it.scan is ScanState.Over }
        results.value = nothing
        state.value = ScanState.Over(0, 0, 0)
        model.until("gone") { it.toCheck().isEmpty() }
        state.value = ScanState.Over(0, 0, 1)
        results.value = one
        model.until("back") { it.toCheck() == listOf(1L) }
        reading.cancelAndJoin()
        said.distinct() shouldContainExactly listOf(
            ScanState.Running(0, 1) to emptyList(),
            ScanState.Over(0, 0, 1) to listOf(1L),
            ScanState.Over(0, 0, 0) to emptyList(),
        )
    }

    @Test
    fun `it only goes on the trackers its row names`() = runBlocking<Unit> {
        world.loggedIn.value = listOf(world.aniList)
        val model = found(1)
        model.row(TrackTab.CHECK, 1).on.keys shouldBe setOf(2L)
        world.loggedIn.value += world.mal
        model.answer(setOf(1))
        world.work()
        world.linked() shouldBe mapOf(2L to 11L)
    }

    @Test
    fun `one he took off everywhere stays off, also where he logs in later`() = runBlocking<Unit> {
        world.has(world.manga(1))
        val manga = world.series.value.getValue(1)
        world.wishes.leaveOutEverywhere(manga)
        val match = Match.of(world.entry(aniList = 11))
        world.app.track(manga, match, isPrivate = false, only = emptyList(), isKept = true) shouldBe false
        world.loggedIn.value += world.shikimori
        world.finder.wanted(manga) shouldBe emptyMap()
    }

    @Test
    fun `new ones come in after those he looks at`() = runBlocking<Unit> {
        val model = found(3)
        model.answer(setOf(1))
        model.until("answered") { it.toCheck() == listOf(2L, 3L) }
        world.lastRead[4] = Instant.fromEpochMilliseconds(9)
        world.has(world.manga(4, called = NAMES[3]))
        world.scanAll()
        model.until("found another") { it.toCheck() == listOf(2L, 3L, 4L) }
    }

    // Undo

    @Test
    fun `it can be taken back before and after it is tracked`() = runBlocking<Unit> {
        val model = found(2)
        model.answer(setOf(1, 2))
        model.undo(1)
        model.until("one taken back") { it.tracked().keys == setOf(2L) && it.missed().keys == setOf(1L) }
        world.work()
        model.until("one tracked") { it.tracked() == mapOf(2L to null) }
        world.listed shouldBe mapOf(2L to setOf(12L), 1L to setOf(22L))
        model.undo(2)
        val page = model.until("both taken back") { it.missed().size == 2 }
        page.missed().values.toSet() shouldBe setOf(Say.Why(NotTracked.REMOVED) to Act.TRACK)
        page.toCheck().shouldBeEmpty()
        world.listed.values.flatten().shouldBeEmpty()
    }

    @Test
    fun `a scan that begins before it is tracked leaves it alone, and it can still be undone`() = runBlocking<Unit> {
        val model = found(1)
        model.answer(setOf(1))
        world.scanAll()
        model.until("still on its way") { it.scan is ScanState.Over && it.tracked() == mapOf(1L to Say.Queued) }
        world.work()
        model.until("tracked") { it.tracked() == mapOf(1L to null) }
        model.undo(1)
        model.until("undone") { it.missed().keys == setOf(1L) }
        world.links.value.shouldBeEmpty()
    }

    // What went wrong

    @Test
    fun `what a tracker turns down is said in its words, and tried again from there`() = runBlocking<Unit> {
        val model = found(1)
        world.refusing[2] = { Refused("Too many chapters") }
        model.answer(setOf(1))
        world.work()
        val page = model.until("refused") { it.missed().isNotEmpty() }
        page.missed() shouldBe mapOf(1L to (Say.Why(NotTracked.REFUSED, "AniList", "Too many chapters") to Act.RETRY))
        // It is on the other
        page.tracked().keys shouldBe setOf(1L)
        page.rows(TrackTab.TRACKED).single().on shouldBe mapOf(1L to OnTracker.TRACKED, 2L to OnTracker.REFUSED)
        page.scan shouldBe ScanState.Over(1, 0, 0)

        world.refusing.clear()
        model.retry(1)
        model.until("in line") { it.missed().isEmpty() && it.tracked() == mapOf(1L to Say.Queued) }
        world.work()
        model.until("tracked") { it.tracked() == mapOf(1L to null) }
        world.listed shouldBe mapOf(2L to setOf(11L), 1L to setOf(21L))
    }

    @Test
    fun `one that was turned down and that he linked himself since has nothing to be tried again`() =
        runBlocking<Unit> {
            world.loggedIn.value = listOf(world.aniList)
            val model = found(1)
            world.refusing[2] = { Refused("No") }
            model.answer(setOf(1))
            world.work()
            model.until("refused") { it.missed().isNotEmpty() }
            world.links.value += world.link(1, 2, 11)
            world.storeLinks()
            world.scanAll()
            model.until("nothing left") { it.scan is ScanState.Over && it.lists.isEmpty() }
        }

    @Test
    fun `without a connection it waits, and isn't to check meanwhile`() = runBlocking<Unit> {
        val model = found(1)
        world.isOnline = false
        world.broken += listOf(1L, 2L)
        model.answer(setOf(1))
        world.work() shouldBe AutoTracking.Outcome.LATER
        model.until("waiting") { it.tracked() == mapOf(1L to Say.Queued) }.lists.map { it.tab } shouldContainExactly
            listOf(TrackTab.TRACKED)
        world.isOnline = true
        world.broken.clear()
        world.work()
        model.until("tracked") { it.tracked() == mapOf(1L to null) }
    }

    @Test
    fun `where the login is gone it asks for that, and goes on once he has one`() = runBlocking<Unit> {
        world.loggedIn.value = listOf(world.aniList)
        val model = found(1)
        model.answer(setOf(1))
        world.loggedOut += 2
        world.work()
        model.until("logged out") {
            it.missed() == mapOf(1L to (Say.Why(NotTracked.LOGGED_OUT, "AniList") to Act.LOG_IN))
        }
        world.loggedOut -= 2
        world.trackPreferences.trackPassword(world.aniList).set("another")
        model.until("in line") { it.tracked() == mapOf(1L to Say.Queued) }
        world.work()
        model.until("tracked") { it.tracked() == mapOf(1L to null) }
    }

    /** He had it tracked, the login was gone, and [meanwhile] he did something before he had one again. */
    private suspend fun afterLogin(meanwhile: suspend () -> Unit): TrackPageModel {
        world.loggedIn.value = listOf(world.aniList)
        val model = found(1)
        model.answer(setOf(1))
        world.loggedOut += 2
        world.work()
        model.until("logged out") { it.missed().keys == setOf(1L) }
        meanwhile()
        world.loggedOut -= 2
        world.begun { world.trackPreferences.trackPassword(world.aniList).set("another") }
        world.work()
        return model
    }

    @Test
    fun `one in incognito by the new login isn't tracked, and is to check after`() = runBlocking<Unit> {
        val model = afterLogin { world.incognito.value = true }
        world.tries.shouldBeEmpty()
        world.incognito.value = false
        world.scanAll()
        world.work()
        world.tries.shouldBeEmpty()
        model.until("to check") { it.toCheck() == listOf(1L) }
    }

    @Test
    fun `nor one that is locked by then`() = runBlocking<Unit> {
        val _ = afterLogin { HiddenSeries.publish(hidden = setOf(1), locked = setOf(1)) }
        world.tries.shouldBeEmpty()
    }

    @Test
    fun `nor one he left out meanwhile`() = runBlocking<Unit> {
        val _ = afterLogin { world.wishes.leaveOut(world.series.value.getValue(1), setOf(2)) }
        world.tries.shouldBeEmpty()
    }

    @Test
    fun `one he wants private by the new login is private`() = runBlocking<Unit> {
        val _ = afterLogin { world.wishes.keepPrivate(world.series.value.getValue(1)) }
        world.links.value.map { it.remoteId to it.private } shouldContainExactly listOf(11L to true)
    }

    @Test
    fun `with the login of another account he is asked again`() = runBlocking<Unit> {
        world.loggedIn.value = listOf(world.aniList)
        world.logIn(world.aniList, "one")
        val model = found(1)
        model.answer(setOf(1))
        world.loggedOut += 2
        world.work()
        model.until("logged out") { it.missed().keys == setOf(1L) }
        world.loggedOut -= 2
        world.begun { world.logIn(world.aniList, "two") }
        world.work()
        world.scanned()
        model.until("to check") { it.toCheck() == listOf(1L) && it.missed().isEmpty() }
        world.tries.shouldBeEmpty()
    }

    @Test
    fun `one he tracks on its own page is nothing to check any more`() = runBlocking<Unit> {
        val model = found(2)
        world.app.of(1, world.appScope).track(Match.of(world.entry(aniList = 77)))
        model.until("left to its page") { it.toCheck() == listOf(2L) }
        model.answer(setOf(1, 2))
        world.work()
        world.links.value.filter { it.mangaId == 1L }.map { it.remoteId } shouldContainExactly listOf(77L)
    }

    @Test
    fun `while the scan runs what was found can be settled already`() = runBlocking<Unit> {
        world.has(world.manga(1, called = NAMES[0]), world.manga(2, called = NAMES[1]))
        val answer = CompletableDeferred<Unit>()
        val byName = world.byName
        world.byName = { name ->
            if (name == NAMES[1]) answer.await()
            byName(name)
        }
        val model = model()
        val work = async(Dispatchers.IO) { world.scanAll() }
        model.until("the first") { it.scan is ScanState.Running && it.toCheck() == listOf(1L) }
        model.answer(setOf(1, 2))
        world.work()
        model.until("tracked") { it.scan is ScanState.Running && it.tracked() == mapOf(1L to null) }
        answer.complete(Unit)
        work.await()
        // The other wasn't there to be seen
        model.until("the second") { it.scan is ScanState.Over && it.toCheck() == listOf(2L) }
    }

    @Test
    fun `without a tracker of its match there is nothing to check`() {
        val lists = TrackLists(listOf(contractTracker(4)), TimeZone.UTC) { "" }
        val series = ScannedSeries(1, "1", MangaCover(1, 9, true, null, null))
        val match = Match("1", "manga", null, "", mapOf(AniList to "1"))
        val results = ScanResults(emptyList(), emptyList(), listOf(ScanResults.ToCheck(series, match)), emptyList())
        val now = TrackNow(ScanState.None, results, LocalDate(1970, 1, 3))
        lists.check(now, emptyList()).count shouldBe 0
    }

    // What he saw

    private val clock = TestTimeSource()
    private val sight = CheckSight(clock)

    private fun CheckSight.show(vararg ids: Long) = show(
        ids.map { TrackItem.Row(ScannedSeries(it, "$it", MangaCover(it, 9, true, null, null))) },
    )

    @Test
    fun `a double tap doesn't take the next screenful`() {
        sight.show(1, 2)
        sight.look() shouldBe 1.seconds
        sight.ready.shouldBeEmpty()
        clock += 1.seconds
        sight.look().shouldBeNull()
        sight.forTap() shouldBe setOf(1L, 2L)
        sight.show(3, 4)
        sight.isJustMoved shouldBe true
        sight.forTap().shouldBeEmpty()
        clock += 999.milliseconds
        val _ = sight.look()
        sight.forTap().shouldBeEmpty()
        clock += 1.milliseconds
        sight.look().shouldBeNull()
        sight.forTap() shouldBe setOf(3L, 4L)
        sight.isJustMoved shouldBe false
    }

    @Test
    fun `what comes in changes nothing for a tap that is on its way`() {
        sight.show(1)
        clock += 2.seconds
        sight.look().shouldBeNull()
        sight.show(1, 2)
        sight.isJustMoved shouldBe false
        sight.look() shouldBe 1.seconds
        sight.ready shouldBe setOf(1L)
        clock += 1.seconds
        val _ = sight.look()
        sight.ready shouldBe setOf(1L, 2L)
        // The button said so just now
        sight.forTap() shouldBe setOf(1L)
        sight.press(true)
        clock += 2.seconds
        val _ = sight.look()
        sight.ready shouldBe setOf(1L)
        sight.press(false)
        sight.forTap() shouldBe setOf(1L, 2L)
    }

    private companion object {
        val NAMES = listOf("Harbour", "Minato", "Sakura", "Emma")
    }
}
