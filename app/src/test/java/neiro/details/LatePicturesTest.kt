package neiro.details

import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import neiro.details.EditSession.Companion.with
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.MangaCover
import java.io.File

/** Pictures that take a while: what the user does meanwhile, and which of them count then. */
@OptIn(ExperimentalCoroutinesApi::class)
class LatePicturesTest {

    /** Series 1 and 2 in the editor, 1 with a cover of the user's 400 wide. */
    private class Editor(private val test: TestScope) {
        val own = OwnCover(File("own"))
        var session: EditSession? = open(own)

        /** The covers there are, by series, and those that came once the editor was closed. */
        val covers = mutableMapOf<Long, Any?>(1L to "own")
        val stored = ArrayList<Pair<Long, SeriesDraft>>()

        /** The banner series 1 has, whichever editor gave it. */
        var banner: Edit<String>? = null
        private val loads = HashMap<PictureFrom, CompletableDeferred<Picture?>>()
        val late = LatePictures(
            { session },
            ::change,
            look = { from ->
                when (from) {
                    PictureFrom.Kept(own.file) -> picture("own", 400)
                    PictureFrom.Kept(File("odd")) -> picture("odd", null)
                    else -> load(from).await()
                }
            },
            coverNow = { CompletableDeferred(covers[it] ?: "none") },
            bannerNow = { banner },
            store = { id, give -> stored += id to give(draft(id)) },
        )

        fun open(cover: OwnCover?) = listOf(1L, 2L).fold(EditSession(listOf(1, 2))) { session, id ->
            session.loaded(id, draft(id, cover.takeIf { id == 1L }))
        }

        private fun draft(id: Long, cover: OwnCover? = null) = SeriesDraft(
            EditedSeries(SeriesDetails("Series $id"), SeriesEdits.NONE),
            MangaCover(id, 1, true, null, null),
            cover,
        )

        fun change(change: (EditSession) -> EditSession) {
            session = session?.let(change)
        }

        private fun load(from: PictureFrom) = loads.getOrPut(from) { CompletableDeferred() }

        /** The cover called [name] has loaded, so many pixels [wide]. */
        fun loaded(name: String, wide: Int?) = load(from(name)).complete(picture(name, wide))

        /** As Take all of a tracker whose cover is called [name]. */
        fun take(name: String, author: String = name) {
            val told = Reply.Told(ANILIST, SeriesDetails(title = "", author = author), from(name))
            val id = session!!.id
            var step: EditSession.Step? = null
            change { before ->
                before.filled(id, listOf(told), isAll = true)
                    .also { after -> step = after.lastStep.takeIf { it !== before.lastStep } }
            }
            val _ = test.launch(UnconfinedTestDispatcher(test.testScheduler)) { late.take(id, listOf(told), step) }
        }

        fun pick(name: String) {
            val _ = test.launch(UnconfinedTestDispatcher(test.testScheduler)) {
                late.pick(PictureKind.COVER, { OwnCover(load(from(name)).await()!!.file) }, SeriesDraft::with)
            }
        }

        fun pickBanner(name: String) {
            val _ = test.launch(UnconfinedTestDispatcher(test.testScheduler)) {
                late.pick(PictureKind.BANNER, { load(from(name)).await()!!.file.path }) { draft, banner ->
                    draft.with(OneField.Banner.set(draft.series, banner))
                }
            }
        }

        fun close() {
            late.closed(session!!)
            session = null
        }

        fun cover(id: Long = 1) = session!!.drafts.getValue(id).cover?.file?.path

        private fun from(name: String) = PictureFrom.Kept(File("at $name"))
        private fun picture(name: String, wide: Int?) = Picture(File(name), wide, wide)
    }

    private fun editor(block: Editor.() -> Unit) = runTest { Editor(this).block() }

    @Test
    fun `a tracker's goes only for a larger one than the user's`() {
        for ((wide, cover) in listOf(200 to "own", 400 to "own", 500 to "theirs", null to "own")) {
            editor {
                take("theirs")
                loaded("theirs", wide)
                withClue(wide) { cover() shouldBe cover }
            }
            editor {
                take("theirs")
                close()
                loaded("theirs", wide)
                withClue("$wide, closed") { stored.map { it.second.cover?.file?.path } shouldBe listOf(cover) - "own" }
            }
        }
    }

    @Test
    fun `the user's stays where its size can't be told`() = editor {
        change { it.stepped(1) { draft -> draft.with(OwnCover(File("odd"))) } }
        take("theirs")
        loaded("theirs", 500)
        cover() shouldBe "odd"
    }

    @Test
    fun `one the user takes back, resets or decides otherwise about doesn't come`() {
        val other = OwnCover(File("other"))
        val changes = listOf<Pair<String?, (EditSession) -> EditSession>>(
            "own" to EditSession::undone,
            null to EditSession::reset,
            null to { session -> session.stepped(1) { it.copy(cover = null) } },
            "other" to { session -> session.stepped(1) { it.with(other) } },
            "own" to { session -> session.keeping(PictureKind.COVER) },
        )
        for ((cover, change) in changes) {
            // Take all with text of its own and without, and one the user picked
            for (ask in listOf<Editor.() -> Unit>({ take("late") }, { take("late", author = "") }, { pick("late") })) {
                for (isClosed in listOf(false, true)) {
                    editor {
                        change { session -> session.done { TypedField.TITLE.set(it, "Mine") } }
                        ask()
                        change(change)
                        cover() shouldBe cover
                        if (isClosed) close()
                        loaded("late", 500)
                        if (!isClosed) cover() shouldBe cover
                        stored.shouldBeEmpty()
                    }
                }
            }
        }
    }

    @Test
    fun `other edits don't keep it from coming, and Undo takes it with its step`() = editor {
        take("late")
        change { session -> session.done { TypedField.TITLE.set(it, "Mine") } }
        change { it.undone() }
        change { session -> session.done { TypedField.TITLE.set(it, "Mine") } }
        change { it.next() }
        loaded("late", 500)
        cover() shouldBe "late"
        cover(2) shouldBe null
        change { it.undone() }
        cover() shouldBe "late"
        change { it.undone() }
        cover() shouldBe "own"
        session!!.canUndo shouldBe false
    }

    @Test
    fun `of two the user picks the later counts, whichever is there first`() {
        for (first in listOf("link", "file")) {
            editor {
                pick("link")
                pick("file")
                loaded(first, 10)
                loaded("link", 10)
                loaded("file", 10)
                cover() shouldBe "file"
                change { it.undone() }
                cover() shouldBe "own"
            }
        }
    }

    @Test
    fun `one the user picks is always taken, also over Take all after it`() = editor {
        pick("mine")
        take("theirs")
        loaded("theirs", 500)
        cover() shouldBe "own"
        loaded("mine", 10)
        cover() shouldBe "mine"
    }

    @Test
    fun `after Done it gets to its series, unless that has another cover by then`() {
        for (ask in listOf<Editor.() -> Unit>({ take("late") }, { pick("late") })) {
            editor {
                ask()
                close()
                loaded("late", 500)
                stored.map { (id, draft) -> id to draft.cover?.file?.path } shouldContainExactly listOf(1L to "late")
            }
            editor {
                ask()
                close()
                covers[1] = "another"
                loaded("late", 500)
                stored.shouldBeEmpty()
            }
        }
    }

    @Test
    fun `after Done a banner gets to its series too, unless that has another by then`() {
        editor {
            pickBanner("late")
            close()
            loaded("late", 500)
            stored.map { (id, draft) -> id to draft.series.edits.banner?.value } shouldContainExactly
                listOf(1L to "late")
        }
        editor {
            pickBanner("late")
            close()
            banner = Edit("another")
            loaded("late", 500)
            stored.shouldBeEmpty()
        }
    }

    @Test
    fun `an editor closed before its series is there doesn't wait for its picture`() {
        for (ask in listOf<Editor.() -> Unit>({ pick("late") }, { pickBanner("late") })) {
            editor {
                ask()
                close()
                late.opened(1)
                session = EditSession(listOf(2, 1)).loaded(2, open(own).drafts.getValue(2))
                late.opened(1)
                session = null
                loaded("late", 500)
                stored.map { it.first } shouldContainExactly listOf(1L)
            }
        }
    }

    @Test
    fun `with the editor open again it is waited for there`() {
        fun Editor.again() {
            pick("late")
            close()
            session = open(own)
            late.opened(1)
        }
        editor {
            again()
            loaded("late", 500)
            cover() shouldBe "late"
            stored.shouldBeEmpty()
        }
        editor {
            again()
            change { it.reset() }
            loaded("late", 500)
            cover() shouldBe null
            stored.shouldBeEmpty()
        }
    }

    private companion object {
        const val ANILIST = 2L
    }
}
