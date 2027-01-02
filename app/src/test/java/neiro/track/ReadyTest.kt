package neiro.track

import androidx.lifecycle.viewModelScope
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.mockk.clearAllMocks
import io.mockk.coEvery
import io.mockk.mockkObject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.TimeZone
import neiro.library.HiddenSeries
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import tachiyomi.core.common.preference.Preference
import tachiyomi.domain.manga.model.MangaCover
import tachiyomi.domain.manga.model.MangaTracker.AniList
import tachiyomi.domain.manga.model.MangaTracker.Kitsu
import tachiyomi.domain.manga.model.MangaTracker.MyAnimeList
import java.io.IOException
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** What waits for the user's tap, and what he has looked through himself: a category or a selection. */
@Timeout(120)
class ReadyTest {

    private val world = TrackingWorld(Dispatchers.Unconfined)
    private val models = ArrayList<TrackPageModel>()

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        world.loggedIn.value = listOf(world.aniList, world.mal)
        world.bySource = { emptyMap() }
    }

    @AfterEach
    fun tearDown() {
        runBlocking { models.forEach { it.viewModelScope.coroutineContext.job.cancelAndJoin() } }
        world.close()
        Dispatchers.resetMain()
    }

    private fun model(door: TrackDoor? = null, isAnswer: Boolean = false) = TrackPageModel(
        scan = world.scan,
        app = world.app,
        zone = TimeZone.UTC,
        sourceName = { "Source $it" },
        opened = door,
        isAnswer = isAnswer,
        dispatcher = Dispatchers.Unconfined,
    ).also { models += it }

    /** The page for [scope], once it was looked through. */
    private suspend fun scanned(scope: TrackScope): TrackPageModel {
        val door = world.begun { world.scan.open(scope) }
        world.scanned() shouldBe AutoTracking.Outcome.DONE
        return model(door).also { it.until("over") { page -> page.scan is ScanState.Over } }
    }

    private fun picked(vararg ids: Long) = TrackScope.Selection(ids.toList())

    /** [count] series that are 11, 12 and so on where their source says, on AniList and on MyAnimeList. */
    private fun has(count: Int) = world.has(
        *(1L..count).map {
            world.manga(it, AniList to "${10 + it}", MyAnimeList to "${10 + it}")
        }.toTypedArray(),
    )

    private fun TrackPageState.rows(tab: TrackTab) =
        lists.find { it.tab == tab }?.items.orEmpty().filterIsInstance<TrackItem.Row>()

    private fun TrackPageState.ids(tab: TrackTab) = rows(tab).map { it.series.id }

    private fun TrackPageState.tracked() = rows(TrackTab.TRACKED).associate { it.series.id to it.say }

    private fun TrackPageState.missed() = rows(TrackTab.NOT_TRACKED).associate { it.series.id to (it.say to it.act) }

    private suspend fun TrackPageModel.until(what: String, isSo: (TrackPageState) -> Boolean): TrackPageState = try {
        withTimeout(20.seconds) { state.filterNotNull().first(isSo) }
    } catch (e: TimeoutCancellationException) {
        val now = state.value
        throw AssertionError("Never $what: ${now?.scan} ${now?.lists?.map { it.tab to it.items.take(9) }}", e)
    }

    private suspend fun TrackPageModel.tick(id: Long, isTicked: Boolean) = tick(
        until("there") {
            id in it.ids(TrackTab.READY)
        }.rows(TrackTab.READY).single { it.series.id == id },
        isTicked,
    )

    /** All that is on a list, as tracker to entry. */
    private fun listed() = world.listed.filterValues { it.isNotEmpty() }

    // What is looked through

    @Test
    fun `a category has those under it, and those not started`() = runBlocking<Unit> {
        has(5)
        world.nest(7, 8)
        world.nest(9)
        world.categories += mapOf(1L to listOf(7L), 2L to listOf(8L, 9L), 3L to listOf(9L), 4L to listOf(7L, 9L))
        world.unread += 1
        val page = scanned(TrackScope.Category(7)).until("found") { it.ids(TrackTab.READY).size == 3 }
        page.ids(TrackTab.READY).toSet() shouldBe setOf(1L, 2L, 4L)
        page.view.scopes shouldContainExactly listOf(TrackScope.Category(7))
        page.scan shouldBe ScanState.Over(0, 3, 0)
        scanned(TrackScope.Category(8)).until("found") { it.ids(TrackTab.READY) == listOf(2L) }
        // Those in none
        scanned(TrackScope.Category(0)).until("found") { it.ids(TrackTab.READY) == listOf(5L) }
    }

    @Test
    fun `all of the library is what he started`() = runBlocking<Unit> {
        has(3)
        world.unread += 2
        scanned(TrackScope.Library).until("found") { it.ids(TrackTab.READY).toSet() == setOf(1L, 3L) }
    }

    @Test
    fun `a selection leaves out what is locked or incognito, and only says how many`() = runBlocking<Unit> {
        has(4)
        world.has(world.manga(5, AniList to "15").copy(source = 0))
        HiddenSeries.publish(hidden = setOf(1), locked = setOf(1, 2))
        val page = scanned(picked(1, 2, 3, 5)).until("found") { it.ids(TrackTab.READY) == listOf(3L) }
        page.view.hidden shouldBe 2
        page.lists.map { it.tab } shouldContainExactly listOf(TrackTab.READY)
        // Neither a category nor the library says it
        scanned(TrackScope.Category(0)).until("found") { it.ids(TrackTab.READY).size == 2 }.view.hidden shouldBe 0
        world.incognito.value = true
        val none = scanned(picked(3, 4)).until("over") { it.view.hidden == 2 }
        none.lists.shouldBeEmpty()
        none.scan shouldBe ScanState.Over(0, 0, 0)
    }

    @Test
    fun `one locked while it waits is gone from the page, and isn't tracked`() = runBlocking<Unit> {
        has(2)
        val model = scanned(picked(1, 2))
        HiddenSeries.publish(hidden = setOf(1), locked = setOf(1))
        model.until("gone") { it.ids(TrackTab.READY) == listOf(2L) }
        model.trackReady(setOf(1, 2))
        world.work()
        model.until("tracked") { it.tracked() == mapOf(2L to null) }
        listed() shouldBe mapOf(1L to setOf(12L), 2L to setOf(12L))
    }

    @Test
    fun `one in incognito since isn't tracked by a tap on its way, and is ready again after`() = runBlocking<Unit> {
        has(1)
        val model = scanned(picked(1))
        world.incognito.value = true
        world.app.trackReady(mapOf(1L to setOf(1L, 2L)), isPrivate = false) shouldBe setOf(1L)
        model.until("gone") { it.lists.isEmpty() }
        world.work()
        listed() shouldBe emptyMap()
        world.incognito.value = false
        model.until("back") { it.ids(TrackTab.READY) == listOf(1L) }
    }

    @Test
    fun `it goes where its row says, and stays private`() = runBlocking<Unit> {
        has(2)
        world.auto.skip(world.series.value.getValue(1), setOf(2))
        world.finder.keepPrivate(world.series.value.getValue(2))
        world.scanAll()
        val model = model()
        val page = model.until("ready") { it.ids(TrackTab.READY).size == 2 }
        page.rows(TrackTab.READY).associate { it.series.id to it.on.keys } shouldBe
            mapOf(1L to setOf(1L), 2L to setOf(2L))
        model.trackReady(setOf(1, 2))
        world.work()
        world.links.value.map { Triple(it.mangaId, it.trackerId, it.private) } shouldContainExactly
            listOf(Triple(1L, 1L, false), Triple(2L, 2L, true))
    }

    @Test
    fun `one in incognito by the new login isn't tracked, and is ready again after`() = runBlocking<Unit> {
        has(1)
        val model = scanned(picked(1))
        model.trackReady(setOf(1))
        world.loggedOut += listOf(1, 2)
        world.work()
        world.incognito.value = true
        world.loggedOut.clear()
        world.begun { world.trackPreferences.trackPassword(world.aniList).set("another") }
        world.begun { world.trackPreferences.trackPassword(world.mal).set("another") }
        world.work()
        world.tries.shouldBeEmpty()
        world.incognito.value = false
        model.until("back") { page ->
            page.rows(TrackTab.READY).map { it.series.id to it.on.keys } == listOf(1L to setOf(2L, 1L))
        }
    }

    @Test
    fun `taken back while it waits for its turn it stays off, also where it is on another`() = runBlocking<Unit> {
        has(1)
        world.links.value = listOf(world.link(1, 2, 11))
        world.storeLinks()
        world.said.setLibrary(listOf(1), true)
        val model = scanned(picked(1))
        model.trackReady(setOf(1))
        world.auto.undoTracked(1)
        world.read(1)
        world.work()
        world.linked() shouldBe mapOf(2L to 11L)
    }

    @Test
    fun `Check goes where he had it go at the tap, also when its turn comes later`() = runBlocking<Unit> {
        world.has(world.manga(1, MyAnimeList to "11"), world.manga(2, called = "Minato"))
        world.said.setMangaBaka(true)
        world.byId = { _, _ -> listOf(world.entry(aniList = 11, mal = 11)) }
        world.byName = { listOf(world.entry(aniList = 12, called = it)) }
        val model = scanned(picked(1, 2))
        model.until("both") { it.ids(TrackTab.READY) == listOf(1L) && it.ids(TrackTab.CHECK) == listOf(2L) }
        model.setTo(TrackTo(isPrivate = true))
        model.until("private") { it.to.isPrivate }
        // MangaBaka takes its time over the ready one
        val answer = CompletableDeferred<Unit>()
        world.has(world.manga(1, MyAnimeList to "11", Kitsu to "3"))
        world.byId = { _, _ -> answer.await().let { listOf(world.entry(aniList = 11, mal = 11)) } }
        model.trackReady(setOf(1))
        model.answer(setOf(2))
        model.setTo(TrackTo())
        answer.complete(Unit)
        val _ = world.auto.allPicks.first { it.size == 2 }
        world.work()
        world.links.value.associate { it.mangaId to it.private } shouldBe mapOf(1L to true, 2L to true)
    }

    @Test
    fun `with another account it is ready again`() = runBlocking<Unit> {
        world.logIn(world.aniList, "one")
        has(1)
        val model = scanned(picked(1))
        world.broken += 2
        model.trackReady(setOf(1))
        world.work()
        world.broken.clear()
        world.logIn(world.aniList, "two")
        world.work()
        val page = model.until("ready again") { it.ids(TrackTab.READY) == listOf(1L) }
        page.rows(TrackTab.READY).single().on.keys shouldBe setOf(2L)
        listed() shouldBe mapOf(1L to setOf(11L))
    }

    @Test
    fun `a look at its series tracks nothing, a chapter read does where the library is, but not one he unticked`() =
        runBlocking<Unit> {
            has(3)
            world.said.setLibrary(listOf(2), true)
            val model = scanned(picked(1, 2, 3))
            model.tick(1, false)
            val scope = CoroutineScope(Dispatchers.Unconfined + Job())
            listOf(1L, 2L).forEach { SeriesTracking(it, scope, world.app, Dispatchers.Unconfined).start() }
            world.work()
            scope.cancel()
            world.tries.shouldBeEmpty()
            world.read(1, 2)
            world.work()
            listed() shouldBe mapOf(2L to setOf(12L))
            val page = model.until("one tracked") { it.tracked().keys == setOf(2L) }
            page.rows(TrackTab.READY).associate { it.series.id to it.on.keys } shouldBe
                mapOf(1L to setOf(1L, 2L), 2L to setOf(1L), 3L to setOf(1L, 2L))
        }

    @Test
    fun `one read goes where he has the ready ones go, and as privately`() = runBlocking<Unit> {
        has(2)
        world.said.setLibrary(listOf(1, 2), true)
        val model = scanned(picked(1, 2))
        model.setTo(TrackTo(off = setOf(1)))
        world.read(1)
        world.work()
        listed() shouldBe mapOf(2L to setOf(11L))
        model.setTo(TrackTo(isPrivate = true))
        world.read(2)
        world.work()
        world.links.value.map { Triple(it.mangaId, it.trackerId, it.private) } shouldContainExactly
            listOf(Triple(1L, 2L, false), Triple(2L, 2L, true))
    }

    // What he changes there

    private fun TrackPageModel.ticked() =
        state.value!!.rows(TrackTab.READY).filter { it.isTicked(choices.value) }.map { it.series.id }

    @Test
    fun `what he unticked, turned off or wants private is so when he is back, until he has it scanned again`() =
        runBlocking<Unit> {
            has(3)
            val scope = picked(1, 2, 3)
            val door = world.begun { world.scan.open(scope) }
            world.scanned()
            val model = model(door)
            model.tick(1, false)
            model.setTo(TrackTo(off = setOf(1), isPrivate = true))
            val back = model(door)
            back.until("there") { it.ids(TrackTab.READY).size == 3 }.to shouldBe
                TrackTo(off = setOf(1), isPrivate = true)
            back.ticked() shouldContainExactly listOf(2L, 3L)
            // Android ended the app
            world.parts().choices.now.value shouldBe
                back.choices.value

            // One that begins by itself changes nothing
            world.said.setLibrary(listOf(1, 2), false)
            world.begun { world.scan.matchWithMangaBaka(true) }
            world.scanned()
            back.until("over") { it.scan is ScanState.Over && it.ids(TrackTab.READY).size == 3 }.to.isPrivate shouldBe
                true
            back.ticked() shouldContainExactly listOf(2L, 3L)
            back.trackReady(back.ticked())
            world.work()
            world.links.value.map { Triple(it.mangaId, it.trackerId, it.private) } shouldContainExactly
                listOf(Triple(2L, 2L, true), Triple(3L, 2L, true))

            val again = scanned(scope)
            again.until("ready") { 1L in it.ids(TrackTab.READY) }.to shouldBe TrackTo()
            again.choices.value.ticks shouldBe emptyMap()
        }

    @Test
    fun `a scan that begins by itself leaves him what waits where he changed how it goes`() = runBlocking<Unit> {
        has(2)
        val own = mapOf(1L to setOf(1L, 2L), 2L to setOf(1L, 2L))
        for (to in listOf(TrackTo(isPrivate = true), TrackTo(off = setOf(1)))) {
            world.said.setLibrary(listOf(1, 2), false)
            world.scanAll()
            val model = model()
            model.until("ready") { it.ids(TrackTab.READY).size == 2 }
            model.setTo(to)
            // A yes to the library, one to MangaBaka and a login, each before the last is through
            world.begun { world.scan.trackLibrary(listOf(1, 2), true) }
            world.read(1)
            world.begun { world.scan.matchWithMangaBaka(true) }
            world.work()
            world.scanned()
            world.begun { world.scan.trackLibrary(listOf(1, 2), true) }
            world.scanned()
            world.tries.shouldBeEmpty()
            val page = model.until("still his") { it.scan is ScanState.Over && it.ids(TrackTab.READY).size == 2 }
            page.to shouldBe to
            world.scans.results(System.currentTimeMillis()).ready.associate {
                it.series.id to it.trackerIds.toSet()
            } shouldBe
                own
            world.said.setMangaBaka(false)
        }
        val model = model()
        model.until("there") { it.ids(TrackTab.READY).size == 2 }
        model.setTo(TrackTo(isPrivate = true))
        model.trackReady(setOf(1, 2))
        world.work()
        world.links.value.map { Triple(it.mangaId, it.trackerId, it.private) } shouldContainExactly
            listOf(Triple(1L, 2L, true), Triple(2L, 2L, true))
    }

    @Test
    fun `nor one to check that has an id by now, nor the rest of one that is tracked`() = runBlocking<Unit> {
        world.has(world.manga(1, called = "Minato"), world.manga(2, AniList to "12", MyAnimeList to "12"))
        world.said.setLibrary(listOf(2), true)
        world.said.setMangaBaka(true)
        world.byName = { listOf(world.entry(aniList = 11, mal = 11, called = it)) }
        world.scanAll()
        val model = model()
        model.until("both") { it.ids(TrackTab.CHECK) == listOf(1L) && it.ids(TrackTab.READY) == listOf(2L) }
        listed() shouldBe mapOf(2L to setOf(12L))
        model.setTo(TrackTo(off = setOf(1)))
        world.has(world.manga(1, MyAnimeList to "11", called = "Minato"))
        world.begun { world.scan.trackLibrary(listOf(1), true) }
        world.scanned()
        listed() shouldBe mapOf(2L to setOf(12L))
        model.until("ready") { it.ids(TrackTab.READY).toSet() == setOf(1L, 2L) }

        // Once he has it scanned himself all goes by the ticks again
        world.scanAll()
        listed() shouldBe mapOf(2L to setOf(12L), 1L to setOf(11L, 12L))
    }

    @Test
    fun `one to check whose source names an id later goes as privately as he wants it there`() = runBlocking<Unit> {
        world.has(world.manga(1, called = "Minato"))
        world.said.setLibrary(listOf(1, 2), true)
        world.said.setMangaBaka(true)
        world.byName = { listOf(world.entry(aniList = 11, mal = 11, called = it)) }
        world.scanAll()
        val model = model()
        model.until("to check") { it.ids(TrackTab.CHECK) == listOf(1L) }
        model.setTo(TrackTo(isPrivate = true))
        world.has(world.manga(1, AniList to "11", MyAnimeList to "11", called = "Minato"))
        world.begun { world.auto.onNewId(1) }
        world.work()
        world.links.value.map { it.trackerId to it.private } shouldContainExactly listOf(2L to true)
    }

    @Test
    fun `what can't be read any more is private and unticked`() = runBlocking<Unit> {
        world.preferences.edit().putString(Preference.appStateKey("neiro_tracking_choices"), "{").commit()
        val choices = world.parts().choices
        val row = TrackItem.Row(ScannedSeries(1, "1", MangaCover(1, 9, true, null, null)))
        choices.now.value.to.isPrivate shouldBe true
        row.isTicked(choices.now.value) shouldBe false
        choices.tick(1, isTicked = true, isLeftOut = false)
        row.isTicked(choices.now.value) shouldBe true
        choices.begin(listOf(1), isAlone = true)
        choices.now.value shouldBe ReadyChoices.Choices()
    }

    @Test
    fun `where he has it go holds for Check on the same page, whose rows without a tracker stay`() = runBlocking<Unit> {
        world.has(world.manga(1, AniList to "11"))
        world.has(*(2L..4L).map { world.manga(it, called = "$it") }.toTypedArray())
        world.said.setMangaBaka(true)
        world.byName = { name ->
            val id = name.toInt()
            listOf(world.entry(aniList = if (id == 2) null else id, mal = id, id = id.toLong(), called = name))
        }
        val model = scanned(picked(1, 2, 3, 4))
        model.until("both") { it.ids(TrackTab.READY) == listOf(1L) && it.ids(TrackTab.CHECK).size == 3 }
        model.setTo(TrackTo(isPrivate = true))
        val page = model.until("private") { it.to.isPrivate }
        page.rows(TrackTab.CHECK).last().run { series.id to on.keys } shouldBe (2L to emptySet())
        page.checkOn.toSet() shouldBe setOf(1L, 2L)
        model.answer(setOf(2, 3))
        world.work()
        model.setTo(TrackTo(off = setOf(1)))
        model.until("off") { it.to.off.isNotEmpty() }
        model.answer(setOf(2, 4))
        world.work()
        world.links.value.map { Triple(it.mangaId, it.trackerId, it.private) } shouldContainExactly
            listOf(Triple(3L, 2L, true), Triple(4L, 2L, false))
        model.until("left") { it.ids(TrackTab.CHECK) == listOf(2L) }.missed() shouldBe emptyMap()
    }

    @Test
    fun `one he unticked and then skipped isn't ticked when it is ready again`() = runBlocking<Unit> {
        has(2)
        val model = scanned(picked(1, 2))
        model.tick(1, false)
        world.auto.skip(world.series.value.getValue(1), setOf(1, 2))
        model.until("skipped") { it.ids(TrackTab.READY) == listOf(2L) }
        world.said.setLibrary(listOf(1, 2), false)
        world.begun { world.scan.matchWithMangaBaka(true) }
        world.scanned()
        model.until("ready again") { it.scan is ScanState.Over && it.ids(TrackTab.READY).size == 2 }
        model.ticked() shouldContainExactly listOf(2L)
    }

    @Test
    fun `one that can go nowhere any more isn't tracked, and says why`() = runBlocking<Unit> {
        world.has(world.manga(1, MyAnimeList to "21"), world.manga(2, AniList to "12"))
        world.loggedIn.value = listOf(world.aniList)
        world.said.setMangaBaka(true)
        world.byId = { _, _ -> listOf(world.entry(aniList = 11, mal = 21)) }
        val first = world.series.value.getValue(1)
        world.finder.leaveOutEverywhere(first)
        val model = scanned(picked(1, 2))
        model.until("ready") { it.ids(TrackTab.READY).size == 2 }
        world.said.setMangaBaka(false)
        model.trackReady(listOf(1))
        model.until("without ids") { it.missed() == mapOf(1L to (Say.Why(NotTracked.NO_LINKS) to Act.SEARCH)) }
        // He still has it off all
        world.finder.wanted(first) shouldBe emptyMap()
        world.loggedOut += 1
        world.app.trackReady(mapOf(2L to setOf(1L)), isPrivate = false).shouldBeEmpty()
        model.until("logged out") { it.missed().size == 2 }.missed()[2] shouldBe
            (Say.Why(NotTracked.LOGGED_OUT, "MyAnimeList") to Act.LOG_IN)
        world.work()
        world.links.value.shouldBeEmpty()
    }

    @Test
    fun `what is on all his trackers isn't shown`() = runBlocking<Unit> {
        has(2)
        world.links.value = listOf(world.link(1, 1, 11), world.link(1, 2, 11), world.link(2, 2, 12))
        world.storeLinks()
        val page = scanned(picked(1, 2)).until("found") { it.lists.isNotEmpty() }
        page.rows(TrackTab.READY).map { it.series.id to it.on.keys } shouldContainExactly listOf(2L to setOf(1L))
    }

    @Test
    fun `he sees the title he gave it, and its source's is looked up`() = runBlocking<Unit> {
        world.has(world.manga(1, AniList to "11"), world.manga(2, called = "Minato"))
        world.retitle(1, "My harbour")
        world.retitle(2, "My port")
        world.said.setMangaBaka(true)
        world.byName =
            { name -> if (name == "Minato") listOf(world.entry(aniList = 12, called = name)) else emptyList() }
        val page = scanned(picked(1, 2)).until("both") { it.ids(TrackTab.CHECK) == listOf(2L) }
        page.rows(TrackTab.READY).map { it.series.title } shouldContainExactly listOf("My harbour")
        page.rows(TrackTab.CHECK).map { it.series.title } shouldContainExactly listOf("My port")
        ("Minato" in world.asked) shouldBe true
    }

    // Ticked or not, he picks

    @Test
    fun `nothing is on a list before his tap, also where the library is tracked`() = runBlocking<Unit> {
        has(3)
        world.said.setLibrary(listOf(2), true)
        val model = scanned(TrackScope.Category(0))
        world.work()
        val page = model.until("ready") { it.ids(TrackTab.READY).size == 3 }
        page.lists.map { it.tab } shouldContainExactly listOf(TrackTab.READY)
        page.rows(TrackTab.READY).map { it.on.keys }.toSet() shouldBe setOf(setOf(2L, 1L))
        page.readyOn shouldContainExactly listOf(2L, 1L).sortedBy { page.readyOn.indexOf(it) }
        world.tries.shouldBeEmpty()

        // An id that comes with an update is no tap either
        world.auto.onNewId(1)
        world.auto.lineUpNew()
        world.work()
        world.tries.shouldBeEmpty()

        model.tick(2, false)
        val ticked = page.rows(TrackTab.READY).filter { it.isTicked(model.choices.value) }.map { it.series.id }
        model.trackReady(ticked)
        // Before anything is asked
        model.until("on its way") { it.tracked() == mapOf(1L to Say.Queued, 3L to Say.Queued) }
            .ids(TrackTab.READY) shouldContainExactly listOf(2L)
        world.work()
        val after = model.until("tracked") { it.tracked() == mapOf(1L to null, 3L to null) }
        after.scan shouldBe ScanState.Over(2, 1, 0)
        listed() shouldBe mapOf(1L to setOf(11L, 13L), 2L to setOf(11L, 13L))
    }

    @Test
    fun `where a tracker isn't ticked the library's page has Tracked and Ready beside each other`() =
        runBlocking<Unit> {
            has(2)
            world.said.setLibrary(listOf(2), true)
            world.scanAll()
            val model = model()
            val page = model.until("both") { it.tracked().size == 2 && it.ids(TrackTab.READY).size == 2 }
            page.lists.map { it.tab } shouldContainExactly listOf(TrackTab.TRACKED, TrackTab.READY)
            page.readyOn shouldContainExactly listOf(1L)
            page.view shouldBe TrackView(listOf(TrackScope.Library), page.view.since)
            listed() shouldBe mapOf(2L to setOf(11L, 12L))
            model.trackReady(setOf(1))
            world.work()
            model.until("one more") {
                it.ids(TrackTab.READY) == listOf(2L) && it.tracked() == mapOf(1L to null, 2L to null)
            }
            listed() shouldBe mapOf(2L to setOf(11L, 12L), 1L to setOf(11L))
        }

    @Test
    fun `it goes where he wants, and what he leaves out isn't asked for again`() = runBlocking<Unit> {
        has(2)
        val model = scanned(picked(1, 2))
        model.setTo(TrackTo(off = setOf(1)))
        val page = model.until("off") { it.to.off == setOf(1L) }
        page.rows(TrackTab.READY).map { it.on.keys }.toSet() shouldBe setOf(setOf(2L))
        // He can put it on again
        page.readyOn.toSet() shouldBe setOf(1L, 2L)
        model.trackReady(setOf(1))
        world.work()
        model.until("tracked") { it.tracked() == mapOf(1L to null) }.ids(TrackTab.READY) shouldContainExactly listOf(2L)
        listed() shouldBe mapOf(2L to setOf(11L))
    }

    @Test
    fun `privately leaves only trackers that can, and holds for what comes later`() = runBlocking<Unit> {
        has(1)
        world.has(world.manga(2, MyAnimeList to "12"))
        val model = scanned(picked(1, 2))
        model.setTo(TrackTo(isPrivate = true))
        val page = model.until("private") { it.to.isPrivate }
        page.rows(TrackTab.READY).associate { it.series.id to it.on.keys } shouldBe
            mapOf(1L to setOf(2L), 2L to emptySet())
        // The second has nowhere to go
        model.trackReady(setOf(1, 2))
        world.work()
        model.until("tracked") { it.tracked() == mapOf(1L to null) }.ids(TrackTab.READY) shouldContainExactly listOf(2L)
        world.links.value.map { Triple(it.mangaId, it.trackerId, it.private) } shouldContainExactly
            listOf(Triple(1L, 2L, true))
        world.finder.isPrivate(world.series.value.getValue(1)) shouldBe true
    }

    @Test
    fun `a category linked by hand on one tracker is ready on the others, and stays private`() = runBlocking<Unit> {
        world.has(world.manga(1), world.manga(2))
        world.categories += mapOf(1L to listOf(7L), 2L to listOf(7L))
        world.links.value = listOf(world.link(1, 11, 91), world.link(2, 11, 92, isPrivate = true))
        world.storeLinks()
        world.said.setMangaBaka(true)
        world.byId = { _, id -> listOf(world.entry(aniList = id.toInt(), mal = id.toInt(), id = id.toLong())) }
        val model = scanned(TrackScope.Category(7))
        model.until("ready") { it.ids(TrackTab.READY).size == 2 }.rows(TrackTab.READY)
            .associate { it.series.id to it.on.keys } shouldBe mapOf(1L to setOf(1L, 2L), 2L to setOf(2L))
        world.tries.shouldBeEmpty()
        model.trackReady(setOf(1, 2))
        world.work()
        listed() shouldBe mapOf(1L to setOf(91L), 2L to setOf(91L, 92L))
        world.links.value.filter { it.private }.map { it.mangaId to it.trackerId }.toSet() shouldBe
            setOf(2L to 11L, 2L to 2L)
    }

    // What he left out

    @Test
    fun `what he took off or skipped is there again, but not ticked`() = runBlocking<Unit> {
        has(3)
        val first = scanned(picked(1, 2, 3))
        first.trackReady(setOf(1))
        world.work()
        first.until("tracked") { it.tracked() == mapOf(1L to null) }
        first.undo(1)
        first.until("undone") { it.missed() == mapOf(1L to (Say.Why(NotTracked.REMOVED) to Act.TRACK)) }
        world.auto.skip(world.series.value.getValue(2), setOf(1, 2))
        first.until("skipped") { it.missed().keys == setOf(1L, 2L) }
        listed() shouldBe emptyMap()

        val again = scanned(picked(1, 2, 3))
        val page = again.until("ready") { it.ids(TrackTab.READY).size == 3 }
        page.lists.map { it.tab } shouldContainExactly listOf(TrackTab.READY)
        page.rows(TrackTab.READY).associate { it.series.id to it.isTicked(ReadyChoices.Choices()) } shouldBe
            mapOf(1L to false, 2L to false, 3L to true)
        again.tick(1, true)
        val ticked = page.rows(TrackTab.READY).filter { it.isTicked(again.choices.value) }.map { it.series.id }
        ticked.toSet() shouldBe setOf(1L, 3L)
        again.trackReady(ticked)
        world.work()
        again.until("tracked") { it.tracked().keys == setOf(1L, 3L) && it.ids(TrackTab.READY) == listOf(2L) }
        listed() shouldBe mapOf(1L to setOf(11L, 13L), 2L to setOf(11L, 13L))

        // The library's scan still takes neither
        world.said.setLibrary(listOf(1, 2), true)
        world.scanAll()
        listed() shouldBe mapOf(1L to setOf(11L, 13L), 2L to setOf(11L, 13L))
        model().until("over") { it.scan is ScanState.Over && it.missed().keys == setOf(2L) }
            .ids(TrackTab.READY).shouldBeEmpty()
    }

    // How they will stand there

    @Test
    fun `each says how it will stand on the lists`() = runBlocking<Unit> {
        has(1)
        world.unread += 1
        scanned(picked(1)).until("said") { it.rows(TrackTab.READY).singleOrNull()?.say == Say.Will(ReadTo.Nothing) }
    }

    // One scan at a time

    @Test
    fun `one asked for while the library is looked through goes first, and stays his to pick`() = runBlocking<Unit> {
        has(4)
        (1L..4).forEach { world.lastRead[it] = Instant.fromEpochMilliseconds(10 - it) }
        world.said.setLibrary(listOf(2, 1), true)
        val isAsked = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()
        world.refusing[2] = {
            if (isAsked.complete(Unit)) runBlocking { answer.await() }
            null
        }
        val work = async(Dispatchers.IO) { world.scanAll() }
        isAsked.await()
        val door = world.begun { world.scan.open(picked(1, 4)) }
        val model = model(door)
        model.until("begun") { it.scan == ScanState.Running(0, 4) }.lists.first().tab shouldBe TrackTab.READY
        answer.complete(Unit)
        work.await()
        world.scanned()
        // The first was being tracked already
        val page = model.until("over") { it.scan is ScanState.Over && it.ids(TrackTab.READY) == listOf(4L) }
        page.tracked().keys shouldBe setOf(1L)
        page.scan shouldBe ScanState.Over(1, 1, 0)
        listed() shouldBe mapOf(1L to setOf(11L, 12L, 13L), 2L to setOf(11L, 12L, 13L))
        // From the line all of it is there
        val all = model().until("all") { it.tracked().size == 3 && it.ids(TrackTab.READY) == listOf(4L) }
        all.view.scopes shouldContainExactly listOf(TrackScope.Library)
        all.scan shouldBe ScanState.Over(3, 1, 0)
    }

    @Test
    fun `one asked for while it is being tracked only gets where it was on its way to`() = runBlocking<Unit> {
        has(1)
        world.said.setLibrary(listOf(2, 1), true)
        val isAsked = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()
        world.refusing[1] = {
            if (isAsked.complete(Unit)) runBlocking { answer.await() }
            null
        }
        val work = async(Dispatchers.IO) { world.scanAll() }
        isAsked.await()
        val model = model(world.begun { world.scan.open(picked(1)) })
        answer.complete(Unit)
        work.await()
        world.scanned()
        val page = model.until("ready") { it.scan is ScanState.Over && it.ids(TrackTab.READY) == listOf(1L) }
        page.rows(TrackTab.READY).single().on.keys shouldBe setOf(2L)
        page.tracked().keys shouldBe setOf(1L)
        listed() shouldBe mapOf(1L to setOf(11L))
    }

    @Test
    fun `two doors at once share a scan, and each page has its own`() = runBlocking<Unit> {
        has(4)
        val first = world.begun { world.scan.open(picked(1, 2)) }
        val second = world.begun { world.scan.open(picked(2, 3)) }
        world.scanned()
        model(second).until("its own") { it.ids(TrackTab.READY).toSet() == setOf(2L, 3L) }
        model(first).until("what is left") { it.ids(TrackTab.READY) == listOf(1L) }
        val all = model().until("all") { it.ids(TrackTab.READY).size == 3 }
        all.view.scopes shouldContainExactly listOf(first.scope, second.scope)
    }

    @Test
    fun `an answer that has the library tracked leaves him what he asked for`() = runBlocking<Unit> {
        has(3)
        val model = scanned(picked(1, 2))
        world.begun { world.scan.trackLibrary(listOf(1, 2), true) }
        world.scanned()
        model.until("still his") { it.scan is ScanState.Over && it.ids(TrackTab.READY).toSet() == setOf(1L, 2L) }
        listed() shouldBe mapOf(1L to setOf(13L), 2L to setOf(13L))
        // But where he asks for it himself all of it is tracked
        world.scanAll()
        listed() shouldBe mapOf(1L to setOf(11L, 12L, 13L), 2L to setOf(11L, 12L, 13L))
    }

    @Test
    fun `another door ends the scan before, but not what was tracked`() = runBlocking<Unit> {
        has(3)
        val first = scanned(picked(1, 2))
        first.trackReady(setOf(1))
        world.work()
        first.until("tracked") { it.tracked() == mapOf(1L to null) }
        scanned(picked(3)).until("its own") { it.ids(TrackTab.READY) == listOf(3L) }.tracked().keys.shouldBeEmpty()
        model().until("all") { it.tracked() == mapOf(1L to null) && it.ids(TrackTab.READY) == listOf(3L) }
    }

    @Test
    fun `when the library joins, what is behind a door goes first and keeps what was tracked there`() =
        runBlocking<Unit> {
            has(3)
            (1L..3).forEach { world.lastRead[it] = Instant.fromEpochMilliseconds(it) }
            val model = scanned(picked(1, 2))
            model.trackReady(listOf(1))
            world.work()
            model.until("tracked") { it.tracked() == mapOf(1L to null) }
            world.said.setLibrary(listOf(1, 2), false)
            world.begun { world.scan.matchWithMangaBaka(true) }
            world.scans.open(ScanStep.IDS) shouldContainExactly listOf(2L, 3L)
            world.scanned()
            model.until("over") { it.scan is ScanState.Over && it.ids(TrackTab.READY) == listOf(2L) }
                .tracked() shouldBe mapOf(1L to null)
        }

    // Stopping, and going on

    @Test
    fun `cancelled it keeps what it found, and can be started again`() = runBlocking<Unit> {
        world.has(world.manga(1, AniList to "11"), world.manga(2, called = "Minato"))
        world.said.setMangaBaka(true)
        val isAsked = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()
        world.byName = {
            isAsked.complete(Unit)
            answer.await()
            emptyList()
        }
        val door = world.begun { world.scan.open(picked(1, 2)) }
        val model = model(door)
        val work = async(Dispatchers.IO) { world.scanned() }
        isAsked.await()
        world.begun { model.cancel() }
        answer.complete(Unit)
        work.await()
        model.until("stopped") { it.scan == ScanState.Over(0, 1, 0) && it.ids(TrackTab.READY) == listOf(1L) }

        // Before anything came of it the page offers it again
        val next = model(world.begun { world.scan.open(picked(2)) })
        world.begun { next.cancel() }
        next.until("as before") { it.scan == ScanState.None }.view.scopes shouldContainExactly listOf(picked(2))
        world.begun { next.start() }
        world.scanned()
        next.until("looked through") { it.scan is ScanState.Over && it.missed().keys == setOf(2L) }
    }

    @Test
    fun `closed in the middle it goes on, for the same page`() = runBlocking<Unit> {
        has(3)
        world.said.setLibrary(listOf(1, 2), true)
        val door = world.begun { world.scan.open(picked(1, 2)) }
        world.reopen()
        world.isScanWaiting shouldBe true
        world.scanned()
        val page = model(door).until("over") { it.ids(TrackTab.READY).size == 2 }
        page.view.scopes shouldContainExactly listOf(door.scope)
        listed() shouldBe emptyMap()
    }

    @Test
    fun `what couldn't be asked for is ready again`() = runBlocking<Unit> {
        has(1)
        val model = scanned(picked(1))
        model.until("ready") { it.ids(TrackTab.READY) == listOf(1L) }
        mockkObject(world.finder)
        coEvery { world.finder.ids(any(), any()) } throws IOException()
        model.trackReady(setOf(1))
        model.until("ready again") { it.ids(TrackTab.READY) == listOf(1L) && it.tracked().isEmpty() }
        world.work()
        listed() shouldBe emptyMap()
    }

    // In place of an answer

    @Test
    fun `tracking what he chose himself is Ask first, and leaving without isn't`() = runBlocking<Unit> {
        has(2)
        world.said.setMangaBaka(false)
        world.said.asksToTrack.set(false)
        val questions = TrackingQuestionsModel(world.auto, world.scan, world.said, world.logins)
        val door = world.begun { world.scan.open(TrackScope.Library) }
        world.scanned()
        val model = model(door, isAnswer = true)
        model.tick(2, false)
        world.said.openNow().trackers.toSet() shouldBe setOf(1L, 2L)
        world.said.asksToTrack.get() shouldBe false
        (questions.question.value is TrackingQuestion.Library) shouldBe true

        model.trackReady(setOf(1))
        world.said.openNow().isAny shouldBe false
        world.said.trackedOn().shouldBeEmpty()
        world.said.asksToTrack.get() shouldBe true
        questions.question.first { it == null }
        questions.back() shouldBe false
        world.work()
        listed() shouldBe mapOf(1L to setOf(11L), 2L to setOf(11L))
        questions.viewModelScope.coroutineContext.job.cancelAndJoin()
    }

    // Many

    @Test
    fun `a selection of 1,000 is looked through and on its way`() = runBlocking<Unit> {
        world.has(*(1L..1_100L).map { world.manga(it, MyAnimeList to "$it") }.toTypedArray())
        world.said.setMangaBaka(true)
        world.byId = { _, id ->
            // Mocks keep every call with its stack, more than the heap holds
            if (id.toInt() % 100 == 0) clearAllMocks(answers = false, childMocks = false)
            listOf(world.entry(aniList = id.toInt() + 9_000, mal = id.toInt()))
        }
        val ids = (1L..1_000).toList()
        val model = scanned(TrackScope.Selection(ids))
        clearAllMocks(answers = false, childMocks = false)
        model.until("found") { it.ids(TrackTab.READY).size == 1_000 }
        model.trackReady(ids)
        model.until("on its way") { it.tracked().size == 1_000 }.ids(TrackTab.READY).shouldBeEmpty()
        world.auto.allPicks.first { it.size == 1_000 }
        world.scan.results.first { it.ready.isEmpty() && it.picked.size == 1_000 }
        world.auto.run(longest = 1.seconds) shouldBe AutoTracking.Outcome.MORE
        model().until("some tracked") { page ->
            page.tracked().size == 1_000 && page.tracked().values.any { it == null }
        }
        clearAllMocks(answers = false, childMocks = false)
    }
}
