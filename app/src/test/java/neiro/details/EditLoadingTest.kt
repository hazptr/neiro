package neiro.details

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import neiro.details.DetailsLoad.Outcome
import neiro.track.MatchList
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.MangaCover
import java.io.File
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class EditLoadingTest {

    /** Who was asked about which series and by which entry, and its answer once there is one. */
    private class Question(val id: Long, val who: Long, val entry: Long?) {
        val answer = CompletableDeferred<Reply?>()
        var isDropped = false
    }

    private class Editor(test: TestScope, vararg ids: Long, cover: String? = "https://a.test/cover") {
        var session: EditSession? = ids.fold(EditSession(ids.toList())) { session, id ->
            val given = SeriesDetails(title = "Series $id")
            val draft = SeriesDraft(
                EditedSeries(given, SeriesEdits.NONE),
                MangaCover(id, 1, true, cover, null),
                asks = if (id == NOBODY) emptyList() else listOf(ANILIST, KITSU),
            )
            session.loaded(id, draft)
        }
        val asked = ArrayList<Question>()
        val looked = ArrayList<PictureFrom>()

        /** What pictures wait for. */
        var pictures = CompletableDeferred(Unit)
        private val look: suspend (PictureFrom) -> Picture? = { from ->
            looked += from
            pictures.await()
            Picture(File("$from"), 10, 15)
        }
        val loading: EditLoading = EditLoading(
            test.backgroundScope,
            session = { session },
            change = ::change,
            ask = { id, who, entry ->
                val question = Question(id, who, entry).also { asked += it }
                try {
                    question.answer.await()
                } catch (e: CancellationException) {
                    question.isDropped = true
                    throw e
                }
            },
            look = look,
            find = { MatchList.Results.NoMatch },
            pictures = LatePictures(
                { session },
                ::change,
                look,
                coverNow = { error("Closed") },
                bannerNow = { error("Closed") },
                store = { _, _ -> },
            ),
        )

        /** As the model does. */
        fun change(change: (EditSession) -> EditSession) {
            val before = session ?: return
            val after = change(before)
            session = after
            if (after.id != before.id) {
                loading.left(before.id)
                loading.shown(isNext = after.at > before.at)
            }
        }

        val load get() = session!!.draft!!.load
        fun shown(field: TypedField) = field.shown(session!!.draft!!.series)
    }

    private fun told(who: Long, author: String = "", artist: String = "", cover: PictureFrom? = null) =
        Reply.Told(who, SeriesDetails(title = "", author = author, artist = artist), cover)

    @Test
    fun `nothing is asked before the tap, and blanks are filled once all have answered`() = runTest {
        val editor = Editor(this, 1, 2)
        editor.loading.shown(isNext = true)
        runCurrent()
        editor.asked.shouldBeEmpty()

        editor.loading.load()
        runCurrent()
        editor.asked.map { it.who } shouldContainExactly listOf(ANILIST, KITSU)
        // The second is first, but the first counts more
        editor.asked[1].answer.complete(told(KITSU, author = "K", artist = "K"))
        runCurrent()
        editor.load!!.outcome shouldBe Outcome.LOADING
        editor.shown(TypedField.AUTHOR) shouldBe ""
        editor.asked[0].answer.complete(told(ANILIST, author = "A"))
        runCurrent()
        editor.load!!.outcome shouldBe Outcome.LOADED
        editor.shown(TypedField.AUTHOR) shouldBe "A"
        editor.shown(TypedField.ARTIST) shouldBe "K"
        editor.change { it.undone() }
        editor.shown(TypedField.AUTHOR) shouldBe ""
        editor.session!!.canUndo shouldBe false
    }

    @Test
    fun `a slow one is waited for five seconds, then only offers`() = runTest {
        val editor = Editor(this, 1)
        editor.loading.load()
        runCurrent()
        editor.asked[1].answer.complete(told(KITSU, author = "K"))
        advanceTimeBy(4.9.seconds)
        editor.shown(TypedField.AUTHOR) shouldBe ""
        advanceTimeBy(0.2.seconds)
        editor.shown(TypedField.AUTHOR) shouldBe "K"
        editor.load!!.outcome shouldBe Outcome.LOADED

        editor.asked[0].answer.complete(told(ANILIST, author = "A", artist = "A"))
        runCurrent()
        editor.shown(TypedField.AUTHOR) shouldBe "K"
        editor.shown(TypedField.ARTIST) shouldBe ""
        editor.load!!.told.map { it.who } shouldContainExactly listOf(ANILIST, KITSU)
    }

    @Test
    fun `after five seconds without any the first answer fills`() = runTest {
        val editor = Editor(this, 1)
        editor.loading.load()
        advanceTimeBy(6.seconds)
        editor.load!!.outcome shouldBe Outcome.LOADING
        editor.asked[1].answer.complete(told(KITSU, author = "K"))
        runCurrent()
        editor.shown(TypedField.AUTHOR) shouldBe "K"
    }

    @Test
    fun `one that fails doesn't keep the others, and can be asked again alone`() = runTest {
        val editor = Editor(this, 1)
        editor.loading.load()
        runCurrent()
        editor.asked[0].answer.complete(Reply.Failed(isOffline = false))
        editor.asked[1].answer.complete(told(KITSU, author = "K"))
        runCurrent()
        editor.shown(TypedField.AUTHOR) shouldBe "K"
        editor.loading.retry(ANILIST)
        runCurrent()
        editor.load!!.replies[ANILIST] shouldBe Reply.Waiting
        editor.load!!.outcome shouldBe Outcome.LOADED
        editor.asked[2].answer.complete(told(ANILIST, artist = "A"))
        runCurrent()
        editor.shown(TypedField.ARTIST) shouldBe ""
        editor.load!!.told.size shouldBe 2
    }

    @Test
    fun `none of them has anything`() = runTest {
        val editor = Editor(this, 1)
        editor.loading.load()
        runCurrent()
        editor.asked[0].answer.complete(Reply.NotFound)
        editor.asked[1].answer.complete(Reply.Failed(isOffline = true))
        runCurrent()
        editor.load!!.outcome shouldBe Outcome.OFFLINE
        editor.loading.retry()
        runCurrent()
        editor.asked.size shouldBe 4
        // One that wants a login after all isn't shown
        editor.asked[2].answer.complete(null)
        editor.asked[3].answer.complete(Reply.NotFound)
        runCurrent()
        editor.load!!.outcome shouldBe Outcome.NOT_FOUND
        editor.load!!.replies.keys shouldContainExactly setOf(KITSU)
        editor.session!!.canUndo shouldBe false
    }

    @Test
    fun `Next loads the next one, and drops what the last still waited for`() = runTest {
        val editor = Editor(this, 1, 2, NOBODY)
        editor.loading.load()
        runCurrent()
        editor.asked[1].answer.complete(told(KITSU, author = "K"))
        runCurrent()
        editor.change { it.next() }
        runCurrent()
        editor.asked[0].isDropped shouldBe true
        editor.asked[0].answer.complete(told(ANILIST, author = "A"))
        editor.asked.drop(2).map { it.id } shouldContainExactly listOf(2, 2)
        editor.asked.drop(2).forEach { it.answer.complete(told(it.who, author = "Two")) }
        advanceTimeBy(10.seconds)
        editor.shown(TypedField.AUTHOR) shouldBe "Two"
        editor.session!!.drafts.getValue(1).series.edits shouldBe SeriesEdits.NONE
        editor.session!!.drafts.getValue(1).load shouldBe null

        editor.change { it.next() }
        runCurrent()
        editor.load shouldBe null
        // Back to the last one, whose answers are still there
        editor.change { it.undone() }
        editor.session!!.id shouldBe 2
        editor.load!!.outcome shouldBe Outcome.LOADED
        runCurrent()
        editor.asked.size shouldBe 4
    }

    @Test
    fun `closing drops everything, and the next time nothing loads by itself`() = runTest {
        val editor = Editor(this, 1, 2)
        editor.loading.load()
        runCurrent()
        editor.loading.close()
        runCurrent()
        editor.asked.all { it.isDropped } shouldBe true
        editor.change { it.next() }
        runCurrent()
        editor.asked.size shouldBe 2
    }

    @Test
    fun `a picked entry is only asked about its own series`() = runTest {
        val editor = Editor(this, NOBODY, 1)
        editor.loading.search(" Lanterns ")
        runCurrent()
        editor.session!!.draft!!.search!!.run { words to results } shouldBe ("Lanterns" to MatchList.Results.NoMatch)
        editor.loading.load(MANGABAKA, entry = 77)
        runCurrent()
        editor.asked.single().run { who to entry } shouldBe (MANGABAKA to 77L)
        editor.asked[0].answer.complete(told(MANGABAKA, author = "M"))
        runCurrent()
        editor.shown(TypedField.AUTHOR) shouldBe "M"
        // The next one is asked about as ever
        editor.change { it.next() }
        runCurrent()
        editor.asked.drop(1).map { it.who to it.entry } shouldContainExactly listOf(ANILIST to null, KITSU to null)
    }

    @Test
    fun `a series without a cover gets the first there is, in the same step`() = runTest {
        val editor = Editor(this, 1, cover = null)
        val theirs = PictureFrom.Kept(File("theirs"))
        editor.loading.load()
        runCurrent()
        editor.asked[0].answer.complete(told(ANILIST, author = "A"))
        editor.asked[1].answer.complete(told(KITSU, cover = theirs))
        runCurrent()
        editor.session!!.draft!!.cover!!.from shouldBe Origin.tracker(KITSU)
        editor.change { it.undone() }
        editor.session!!.draft!!.cover shouldBe null
        editor.session!!.canUndo shouldBe false
    }

    /** One for whose cover the picture of [ANILIST] is on its way, after five seconds that [KITSU] has taken. */
    private fun TestScope.waiting(author: String = ""): Editor {
        val editor = Editor(this, 1, cover = null)
        editor.pictures = CompletableDeferred()
        editor.loading.load()
        runCurrent()
        editor.asked[0].answer.complete(told(ANILIST, author, cover = PictureFrom.Kept(File("theirs"))))
        advanceTimeBy(5.1.seconds)
        editor.looked.size shouldBe 1
        return editor
    }

    @Test
    fun `a cover on its way still comes when the last one answers`() = runTest {
        val editor = waiting()
        editor.asked[1].answer.complete(Reply.NotFound)
        runCurrent()
        editor.pictures.complete(Unit)
        runCurrent()
        editor.session!!.draft!!.cover?.from shouldBe Origin.tracker(ANILIST)
    }

    @Test
    fun `one the user picked meanwhile stays, and so does what he reset`() = runTest {
        val own = OwnCover(File("own"))
        // With a step of the filling's for it, and without
        for (author in listOf("A", "")) {
            for ((cover, change) in listOf<Pair<OwnCover?, (EditSession) -> EditSession>>(
                own to { session -> session.stepped(1) { it.with(own) } },
                null to EditSession::reset,
            )) {
                val editor = waiting(author)
                editor.change(change)
                editor.pictures.complete(Unit)
                runCurrent()
                editor.session!!.draft!!.cover shouldBe cover
            }
        }
    }

    @Test
    fun `pictures are looked at once, and none with a cover before the page is open`() = runTest {
        val editor = Editor(this, 1)
        val theirs = PictureFrom.Kept(File("theirs"))
        editor.loading.load()
        runCurrent()
        editor.asked.forEach { it.answer.complete(told(it.who, author = "A", cover = theirs)) }
        runCurrent()
        editor.looked.shouldBeEmpty()
        repeat(2) { editor.loading.look(listOf(theirs)) }
        runCurrent()
        editor.loading.look(listOf(theirs))
        runCurrent()
        editor.looked shouldContainExactly listOf(theirs)
        editor.load!!.pictures.keys shouldContainExactly setOf(theirs)
    }

    private companion object {
        const val ANILIST = 2L
        const val KITSU = 3L
        const val MANGABAKA = 11L
        const val NOBODY = 99L
    }
}
