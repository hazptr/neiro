package neiro.story

import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.ui.manga.ChapterList
import eu.kanade.tachiyomi.ui.manga.MangaViewModel
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import neiro.uploads.ChapterListFilter
import neiro.uploads.ChapterUploads
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import java.util.Locale

class ChapterWorkTest {

    private fun chapters(count: Int, read: Int) = List(count) {
        Chapter.create().copy(
            id = it + 1L,
            url = "/$it",
            number = "${it + 1}",
            scanlators = listOf("Group"),
            read =
            it < read,
        )
    }

    private fun input(count: Int, read: Int) = ChapterInput(
        state = MangaViewModel.State.Success(
            manga = Manga.create().copy(id = 1, source = 7),
            source = mockk(),
            sourceName = "",
            isFromSource = false,
            chapters = chapters(count, read).map { ChapterList.Item(it, Download.State.NOT_DOWNLOADED) },
            availableScanlators = setOf("Group"),
            excludedScanlators = emptySet(),
            listFilter = ChapterListFilter.Settings.from(emptySet(), MODE, order = emptyList()) { emptySet() },
        ),
        stand = null,
        kept = emptyMap(),
        fromPlace = false,
        hiddenLanguages = emptySet(),
        mode = MODE,
        ranking = emptyList(),
        locale = Locale.ENGLISH,
    )

    @Test
    fun `what comes in while it works changes nothing of what it works on`() = runTest {
        val isRead = CompletableDeferred<Unit>()
        val worker = ChapterWork.Worker { _, _ ->
            isRead.await()
            chapters(9, 0)
        }
        val inputs = MutableStateFlow(input(3, read = 1))
        val done = mutableListOf<ChapterWork>()
        val work = launch { inputs.map(worker::work).collect(done::add) }
        runCurrent()
        inputs.value = input(5, read = 2)
        inputs.value = input(6, read = 4)
        isRead.complete(Unit)
        runCurrent()
        work.cancel()

        // The one in between is skipped
        done shouldHaveSize 2
        done.zip(listOf(3 to 1, 6 to 4)).forEach { (work, expected) ->
            val (count, read) = expected
            work.state shouldBe work.input.state
            work.state.chapters shouldHaveSize count
            work.count shouldBe count
            work.read shouldBe read
            work.last shouldBe read.toDouble()
            // Of the nine the source has
            work.leftOut shouldHaveSize 9 - count
            work.shows.values.single() shouldBe count
            work.list(isOpen = true).ordered.filterIsInstance<ChapterList.Item>() shouldHaveSize count
        }
    }

    @Test
    fun `reading a chapter doesn't read the groups' chapters again`() = runTest {
        var reads = 0
        val worker = ChapterWork.Worker { _, _ ->
            reads++
            chapters(3, 0)
        }
        val first = worker.work(input(3, read = 1))
        val second = worker.work(input(3, read = 2))
        reads shouldBe 1
        second.facts shouldBe first.facts
        worker.work(input(4, read = 2))
        reads shouldBe 2
    }

    private companion object {
        val MODE = ChapterUploads.Mode.ALL_UPLOADS
    }
}
