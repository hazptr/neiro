package neiro.track

import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import tachiyomi.domain.manga.model.MangaTracker.AniList

/** Series the user gave another title: he sees that everywhere, and MangaBaka is asked by the source's too. */
@Timeout(60)
class EditedTracksTest {

    private val world = TrackingWorld(Dispatchers.Unconfined)

    @BeforeEach
    fun setUp() {
        world.bySource = { emptyMap() }
        world.byName = { name -> if (name == "Harbour") listOf(world.entry(aniList = 11)) else emptyList() }
        world.said.setMangaBaka(true)
        world.said.setLibrary(listOf(2), true)
    }

    @AfterEach
    fun tearDown() = world.close()

    private suspend fun results(): ScanResults {
        world.storeLinks()
        return world.scan.results.first()
    }

    @Test
    fun `one MangaBaka only knows by its source's title is found, and stands there under the user's`() =
        runBlocking<Unit> {
            world.has(world.manga(1))
            world.retitle(1, "My harbour")
            world.scanAll()
            world.asked shouldContainExactly listOf("My harbour", "Harbour")
            val found = results().toCheck.single()
            found.series.title shouldBe "My harbour"
            found.match.title shouldBe "Harbour"
            world.tries.shouldBeEmpty()

            // Known by now
            world.scanAll()
            world.asked.size shouldBe 2
            world.storedTitle(1) shouldBe "Harbour"
        }

    @Test
    fun `the user's title comes first, and is enough when it is known`() = runBlocking<Unit> {
        world.byName = { name -> listOf(world.entry(aniList = if (name == "Minato") 12 else 11, called = name)) }
        world.has(world.manga(1))
        world.retitle(1, "Minato")
        world.scanAll()
        world.asked shouldContainExactly listOf("Minato")
        results().toCheck.single().match.ids[AniList] shouldBe "12"
    }

    @Test
    fun `tracked, ready and not tracked say the user's titles`() = runBlocking<Unit> {
        world.loggedIn.value = listOf(world.aniList, world.mal)
        world.has(world.manga(1, AniList to "11"), world.manga(2, called = "Minato"))
        world.byId = { _, _ -> listOf(world.entry(aniList = 11, mal = 21)) }
        world.retitle(1, "One")
        world.retitle(2, "Two")
        world.scanAll()
        val results = results()
        results.tracked.single().series.title shouldBe "One"
        results.ready.single().series.title shouldBe "One"
        results.notTracked.single().series.title shouldBe "Two"
    }

    @Test
    fun `a title changed after the scan tracks nothing, and is looked up anew`() = runBlocking<Unit> {
        world.byName = { name ->
            when (name) {
                "Harbour" -> listOf(world.entry(aniList = 11))
                "Minato" -> listOf(12, 13).map { world.entry(aniList = it, called = name, id = it + 0L) }
                else -> emptyList()
            }
        }
        world.has(world.manga(1))
        world.scanAll()
        results().toCheck.size shouldBe 1

        world.retitle(1, "Minato")
        val manga = world.series.value.getValue(1)
        world.identity.knownByName(manga).shouldBeNull()
        world.isWorkWaiting.shouldBeFalse()
        world.isScanWaiting.shouldBeFalse()
        // Its page is opened
        val _ = world.titles.find(manga).await()
        results().toCheck.shouldBeEmpty()
        results().notTracked.single().reason shouldBe NotTracked.SEVERAL_MATCHES
        world.scan.state.first() shouldBe ScanState.Over(0, 0, 0)
        world.tries.shouldBeEmpty()
    }

    @Test
    fun `the list to choose from has what is found by the source's title, its name first`() = runBlocking<Unit> {
        world.byName = { name ->
            val other = world.entry(aniList = 10, called = "Harbour lights", id = 10)
            if (name == "Harbour") listOf(other, world.entry(aniList = 11)) else listOf(other)
        }
        world.has(world.manga(1))
        world.retitle(1, "My harbour")
        val list = MatchList(1, world.appScope, world.app, isKnownEmpty = false, Dispatchers.Unconfined)
        val shown = list.state.first { it?.results is MatchList.Results.Found }!!
        shown.words shouldBe "My harbour"
        (shown.results as MatchList.Results.Found).matches.map { it.title } shouldContainExactly
            listOf("Harbour", "Harbour lights")
        world.identity.knownByName(world.series.value.getValue(1))!!.single().title shouldBe "Harbour"
    }
}
