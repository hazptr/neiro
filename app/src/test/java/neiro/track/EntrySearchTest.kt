package neiro.track

import eu.kanade.tachiyomi.data.track.BaseTracker
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.data.track.model.TrackSearch
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import neiro.track.AutoTracking.Pick
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.Manga
import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext

/** What a search selects by itself, what the user's choices do to the other trackers, and what is tracked. */
class EntrySearchTest {

    private val main = MainThread()
    private val scope = CoroutineScope(Job() + main)
    private val appScope = CoroutineScope(Job() + Dispatchers.Unconfined)
    private val manga = Manga.create().copy(id = 1, title = "Harbour", author = "Aoi Mori")

    private val aniList = tracker(2, isPrivate = true)
    private val mal = tracker(1)
    private val kitsu = tracker(3, isPrivate = true)

    /** The ids known before anyone searches, by tracker. */
    private val known = HashMap<Long, Long>()
    private var others: suspend (List<Tracker>) -> List<FoundOn> = { it.map { tracker -> there(tracker.id, 60) } }
    private var matches = false
    private val tracked = ArrayList<Pick>()
    private val ask = mockk<AskTracking> {
        every { matchesOthers } answers { matches }
        coEvery { entryOf(any(), any(), any()) } answers {
            val tracker = secondArg<Tracker>()
            val id = thirdArg<String?>()?.toLong() ?: known[tracker.id]
            if (id == null) {
                AskTracking.Answer(tracker, FoundOn.State.NOT_FOUND)
            } else {
                AskTracking.Answer(tracker, FoundOn.State.THERE, "$id", entry(tracker.id, id, "By id"))
            }
        }
        coEvery { listedAs(any(), any(), any()) } returns null
        coEvery { matching(any(), any(), any()) } coAnswers { others(thirdArg()) }
        every { track(any(), any(), any()) } answers { tracked += secondArg<List<Pick>>() }
    }

    private fun tracker(trackerId: Long, isPrivate: Boolean = false) = mockk<BaseTracker> {
        every { id } returns trackerId
        every { supportsPrivateTracking } returns isPrivate
        coEvery { search(any()) } answers
            { listOf(entry(trackerId, 41, "Harbour lights"), entry(trackerId, 42, "Harbour")) }
    }

    private fun entry(trackerId: Long, id: Long, name: String, author: String? = null) =
        TrackSearch.create(trackerId).apply {
            remote_id = id
            title = name
            tracking_url = ""
            authors = listOfNotNull(author)
            publishing_type = "Manga"
        }

    private fun there(trackerId: Long, id: Long) = FoundOn(trackerId, FoundOn.State.THERE, "$id")

    private fun search(vararg on: Tracker, start: SearchStart = SearchStart()): EntrySearch {
        val sides = on.map { EntrySearch.Side(it) }
        return EntrySearch(manga, null, sides, sides.first(), start, ask, scope, appScope).also {
            it.search()
            settle()
        }
    }

    private fun settle(vararg scopes: CoroutineScope = arrayOf(scope, appScope)) {
        while (scopes.any { scope -> scope.coroutineContext.job.children.any { !it.isCompleted } }) {
            main.runNext()
        }
    }

    /** The test's own thread as the app's main one: what comes back from others waits until the test [settle]s. */
    private class MainThread : CoroutineDispatcher() {
        private val thread = Thread.currentThread()
        private val waiting = LinkedBlockingQueue<Runnable>()

        override fun isDispatchNeeded(context: CoroutineContext) = Thread.currentThread() !== thread

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            waiting += block
        }

        fun runNext() {
            waiting.poll(1, TimeUnit.MILLISECONDS)?.run()
        }
    }

    private fun EntrySearch.pick(id: Long) = select(now.results!!.getOrThrow().first { it.remote_id == id })

    private fun EntrySearch.ids() = sides.filter(::isMarked).associate { it.tracker.id to it.found!!.id }

    private fun EntrySearch.found() = now.results!!.getOrThrow().map { it.remote_id }

    @AfterEach
    fun tearDown() {
        scope.cancel()
        appScope.cancel()
    }

    @Test
    fun `the entry with a known id comes first and is selected`() {
        known[2] = 9
        val search = search(aniList)
        search.found() shouldBe listOf(9L, 42L, 41L)
        search.ids() shouldBe mapOf(2L to "9")
        search.now.isSuggested shouldBe true
    }

    @Test
    fun `without an id only a name with its author is selected`() {
        search(aniList).run {
            found() shouldBe listOf(42L, 41L)
            canTrack shouldBe false
        }
        coEvery { mal.search(any()) } returns
            listOf(entry(1, 41, "Harbour"), entry(1, 42, "Harbour", "Aoi Mori"))
        search(mal).run {
            found() shouldBe listOf(42L, 41L)
            ids() shouldBe mapOf(1L to "42")
        }
        coEvery { mal.search(any()) } returns
            listOf(entry(1, 41, "Harbour", "Aoi Mori"), entry(1, 42, "Harbour", "Aoi Mori"))
        search(mal).canTrack shouldBe false
    }

    @Test
    fun `words of the user keep the tracker's order and select nothing`() {
        known[2] = 9
        coEvery { aniList.search("lights") } returns
            listOf(entry(2, 41, "Harbour lights"), entry(2, 42, "Harbour", "Aoi Mori"))
        val search = search(aniList, mal)
        search.tap(search.now)
        search.words = "lights"
        search.search()
        settle()
        search.found() shouldBe listOf(41L, 42L)
        search.canTrack shouldBe false
    }

    @Test
    fun `a tracker that fails says so, unless the entry is known`() {
        coEvery { aniList.search(any()) } throws IOException()
        search(aniList).now.results!!.isFailure shouldBe true
        known[2] = 9
        search(aniList).found() shouldBe listOf(9L)
    }

    @Test
    fun `one entry on each tracker is tracked at once`() {
        val search = search(aniList, mal, kitsu)
        search.pick(42)
        search.tap(search.sides[1])
        settle()
        search.pick(41)
        search.pick(42)
        settle()
        search.ids() shouldBe mapOf(2L to "42", 1L to "42")
        coVerify(exactly = 0) { ask.matching(any(), any(), any()) }
        coVerify(exactly = 0) { kitsu.search(any()) }

        search.track()
        tracked shouldBe listOf(Pick(2, "42"), Pick(1, "42"))
    }

    @Test
    fun `tapping the tracker that is searched takes its entry back and gives it again`() {
        val search = search(aniList, mal)
        search.pick(42)
        settle()
        search.tap(search.now)
        search.canTrack shouldBe false
        search.now.found?.id shouldBe "42"
        search.tap(search.now)
        search.ids() shouldBe mapOf(2L to "42")
    }

    @Test
    fun `an entry selected finds the others with the switch on, but not over the user's own`() {
        matches = true
        val search = search(aniList, mal, kitsu)
        search.canTrack shouldBe false
        search.pick(42)
        settle()
        search.ids() shouldBe mapOf(2L to "42", 1L to "60", 3L to "60")

        search.tap(search.sides[1])
        settle()
        search.pick(41)
        settle()
        search.ids() shouldBe mapOf(2L to "42", 1L to "41", 3L to "60")
        coVerify { ask.matching(any(), "41", listOf(kitsu)) }
    }

    @Test
    fun `one the matching doesn't have is not found`() {
        matches = true
        others = { on -> on.map { FoundOn(it.id, FoundOn.State.NOT_FOUND) } }
        val search = search(aniList, mal)
        search.pick(42)
        settle()
        search.ids() shouldBe mapOf(2L to "42")
        search.sides[1].found?.state shouldBe FoundOn.State.NOT_FOUND
        search.sides[1].isAsked shouldBe false
    }

    @Test
    fun `what is still being looked for is tracked once it is there, also after the sheet is shut`() {
        matches = true
        val answer = CompletableDeferred<Unit>()
        others = { on ->
            answer.await()
            on.map { there(it.id, 60) }
        }
        val search = search(aniList, mal, kitsu, start = SearchStart(selected = listOf()))
        search.pick(42)
        search.sides[1].isAsked shouldBe true
        search.isPrivate = true
        search.track()
        search.close()
        scope.cancel()
        tracked shouldBe listOf(Pick(2, "42", isPrivate = true))
        answer.complete(Unit)
        settle(appScope)
        // The other can't be private
        tracked shouldBe listOf(Pick(2, "42", isPrivate = true), Pick(3, "60", isPrivate = true))
    }

    @Test
    fun `leaving without tracking ends the matching and tracks nothing`() {
        matches = true
        others = { CompletableDeferred<List<FoundOn>>().await() }
        val search = search(aniList, mal)
        search.pick(42)
        search.close()
        settle()
        tracked.shouldBeEmpty()
    }

    @Test
    fun `private leaves out the trackers that can't be`() {
        val search = search(aniList, mal, start = SearchStart(selected = listOf(there(2, 5), there(1, 6))))
        search.canBePrivate shouldBe true
        search.ids() shouldBe mapOf(2L to "5", 1L to "6")
        search.isPrivate = true
        search.ids() shouldBe mapOf(2L to "5")
        search.track()
        tracked shouldBe listOf(Pick(2, "5", isPrivate = true))
        search.isPrivate = false
        search.ids() shouldBe mapOf(2L to "5", 1L to "6")
        search(mal).canBePrivate shouldBe false
    }

    @Test
    fun `changing the entry shows the one there, which isn't tracked again`() {
        known[2] = 41
        val search = search(aniList, start = SearchStart(trackerId = 2, isChange = true))
        search.found() shouldBe listOf(41L, 42L)
        search.now.isSelected(search.now.results!!.getOrThrow().first()) shouldBe true
        search.canTrack shouldBe false
        search.pick(42)
        settle()
        search.track()
        tracked shouldBe listOf(Pick(2, "42", isChange = true))
    }

    @Test
    fun `nothing is known of a tracker before it is searched`() {
        search(aniList, mal).sides[1].found.shouldBeNull()
        coVerify(exactly = 0) { mal.search(any()) }
    }
}
