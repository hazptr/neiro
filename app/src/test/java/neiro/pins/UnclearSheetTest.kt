package neiro.pins

import androidx.lifecycle.ViewModelStore
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import neiro.downloads.UnclearChoice
import neiro.explorer.ExplorerModel
import neiro.explorer.ShownPages
import neiro.explorer.UnclearPages
import neiro.explorer.UnclearQuestion
import neiro.explorer.UnclearViewModel
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import kotlin.time.Duration.Companion.seconds

/** What is done in the sheet that asks about unclear files goes to the question it was meant for. */
@ExtendWith(PinnedApp.Phone::class)
class UnclearSheetTest {

    /** 11 and 12 are both "Chapter 1", 13 and 14 both "Chapter 2", with one file each. */
    private suspend fun PinnedApp.prepare() {
        source(OLD_SOURCE, "Northwind")
        series(OLD, OLD_SOURCE)
        chapter(11, OLD, 1)
        chapter(12, OLD, 1)
        chapter(13, OLD, 2)
        chapter(14, OLD, 2)
        downloaded(OLD_FOLDER, "Chapter 1", "Chapter 2")
        now.index.rebuild()
    }

    /** Runs [block] with the sheet, which asks about both files. */
    private fun asked(block: suspend PinnedApp.(UnclearViewModel) -> Unit) = pinned {
        prepare()
        val pages = mockk<UnclearPages> {
            every { of(any()) } returns ShownPages(null)
            coEvery { of(any(), any()) } returns ShownPages(null)
        }
        val model = UnclearViewModel(context, now.explorer, pages, now.messages, mockk(relaxed = true))
        val models = ViewModelStore().also { it.put("sheet", model) }
        try {
            now.explorer.scan() shouldBe true
            model.ask(ExplorerModel.unclear(now.explorer.load(emptySet())))
            block(model)
        } finally {
            // Else it listens on after the test
            models.clear()
        }
    }

    private suspend fun UnclearViewModel.done() = withTimeout(20.seconds) { state.first { !it.isWorking } }

    private suspend fun UnclearViewModel.question(at: Int): UnclearQuestion =
        withTimeout(20.seconds) { state.first { it.round.at == at && it.question != null && !it.isWorking } }.question!!

    @Test
    fun `a second tap on the last question's row doesn't answer the next one`() = asked { model ->
        val first = model.question(0)
        val choice = first.choices.first().of
        model.give(first, choice)
        model.question(1).choices.map { it.of.chapter.id }.toSet() shouldBe setOf(13L, 14L)
        model.give(first, choice)
        model.done().round.at shouldBe 1
        now.deleteFromSeries(OLD, choice.chapter.id)
        storage.names(OLD_FOLDER) shouldBe listOf("Chapter 2")
    }

    @Test
    fun `nor do a second Leave, Delete and Undo`() = asked { model ->
        val first = model.question(0)
        model.leave(first)
        val second = model.question(1)
        model.leave(first)
        model.delete(first)
        model.undo(first)
        model.done().question shouldBe second
        storage.names(OLD_FOLDER) shouldBe listOf("Chapter 1", "Chapter 2")
        model.undo(second)
        val again = model.question(0)
        model.undo(second)
        model.leave(second)
        model.done().question shouldBe again
    }

    @Test
    fun `an answer that is no longer right is asked for again with what there is`() = asked { model ->
        val first = model.question(0)
        val choice = first.choices.first().of
        now.download(choice.chapter.id)
        model.give(first, choice)
        val state = model.done()
        state.hasFailed shouldBe true
        state.round.at shouldBe 0
        state.question!!.choices.single { it.of.chapter.id == choice.chapter.id }.of.isDownloaded shouldBe true
    }

    private fun PinnedApp.pages() = UnclearPages(context, now.provider, now.folders, now.sourceManager, mockk())

    @Test
    fun `the pages of a sold chapter aren't asked for`() = pinned {
        prepare()
        val sold = now.chapter(11).copy(name = "\uD83D\uDD12 Chapter 1")
        val pages = pages().of(UnclearChoice(now.manga(OLD), sold, isDownloaded = false), isOneOfMany = false)
        pages.hasFailed shouldBe true
        pages.canRetry shouldBe false
    }

    @Test
    fun `the pages of another series' downloaded chapter are its file's`() = pinned {
        prepare()
        series(NEW, OLD_SOURCE)
        chapter(21, NEW, 5)
        now.download(21)
        val choice = UnclearChoice(now.manga(NEW), now.chapter(21), isDownloaded = true)
        val pages = pages().of(choice, isOneOfMany = false)
        withTimeout(20.seconds) { pages.follow(emptyFlow()) }
        pages.count shouldBe 1
    }
}
