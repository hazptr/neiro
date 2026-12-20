package neiro.explorer

import io.kotest.matchers.shouldBe
import neiro.downloads.FolderRef
import neiro.downloads.KeptRow
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import kotlin.time.Instant

class ExplorerModelTest {

    private val library = Manga.create().copy(id = 1, favoriteAt = Instant.fromEpochMilliseconds(1))
    private val notInLibrary = Manga.create().copy(id = 2)

    private fun chapter(url: String) = Chapter.create().copy(id = url.hashCode().toLong(), url = url, name = url)

    private fun item(status: ExplorerStatus = ExplorerStatus.NONE, bytes: Long = 10) =
        ExplorerChapter("f${bytes}_$status", null, status, bytes)

    @Test
    fun `Delete's figures say when a size is unknown and how many chapters leave the list`() {
        val series = ExplorerSeries(
            FolderRef("S", "T"),
            "T",
            "S",
            SourceState.INSTALLED,
            library,
            ExplorerStatus.NOT_ON_SOURCE,
            listOf(item(bytes = 10), item(bytes = -1), item(ExplorerStatus.NOT_ON_SOURCE, 5).copy(leaves = true)),
        )
        ExplorerSelection(series).let {
            it.bytes shouldBe 15
            it.sizeKnown shouldBe false
            it.leaving shouldBe 1
        }
        ExplorerSelection(series, series.chapters.filter { it.bytes >= 0 }).sizeKnown shouldBe true
        ExplorerSelection(series, series.chapters.take(1)).leaving shouldBe 0
    }

    @Test
    fun `a chapter is Unmatched when a migration brought it, Not on source when its source dropped it`() {
        val kept = mapOf("/u" to KeptRow(origin = "Northwind"), "/k" to KeptRow())
        ExplorerModel.chapterStatus(chapter("/u"), kept) shouldBe ExplorerStatus.UNMATCHED
        ExplorerModel.chapterStatus(chapter("/k"), kept) shouldBe ExplorerStatus.NOT_ON_SOURCE
        ExplorerModel.chapterStatus(chapter("/listed"), kept) shouldBe ExplorerStatus.NONE
        // A file no chapter finds
        ExplorerModel.chapterStatus(null, kept) shouldBe ExplorerStatus.NONE
    }

    @Test
    fun `a folder takes the first status that applies`() {
        val unmatched = listOf(item(ExplorerStatus.NOT_ON_SOURCE), item(ExplorerStatus.UNMATCHED))
        // The source decides first, whatever the series
        ExplorerModel.status(SourceState.UNKNOWN, null, unmatched) shouldBe ExplorerStatus.UNKNOWN_SOURCE
        ExplorerModel.status(SourceState.STUB, library, unmatched) shouldBe ExplorerStatus.SOURCE_REMOVED
        ExplorerModel.status(SourceState.INSTALLED, null, unmatched) shouldBe ExplorerStatus.NOT_IN_LIBRARY
        ExplorerModel.status(SourceState.INSTALLED, notInLibrary, unmatched) shouldBe ExplorerStatus.NOT_IN_LIBRARY
        ExplorerModel.status(SourceState.INSTALLED, library, unmatched) shouldBe ExplorerStatus.UNMATCHED
        ExplorerModel.status(
            SourceState.INSTALLED,
            library,
            listOf(item(ExplorerStatus.NOT_ON_SOURCE), item()),
        ) shouldBe
            ExplorerStatus.NOT_ON_SOURCE
        ExplorerModel.status(SourceState.INSTALLED, library, listOf(item())) shouldBe ExplorerStatus.NONE
    }

    @Test
    fun `orphans are the folders no library series reads`() {
        ExplorerStatus.entries.filter { it.orphan } shouldBe
            listOf(ExplorerStatus.UNKNOWN_SOURCE, ExplorerStatus.SOURCE_REMOVED, ExplorerStatus.NOT_IN_LIBRARY)
    }

    @Test
    fun `an installed source wins over a stub of the same folder name`() {
        ExplorerModel.sourceState(installed = true, stub = true) shouldBe SourceState.INSTALLED
        ExplorerModel.sourceState(installed = false, stub = true) shouldBe SourceState.STUB
        ExplorerModel.sourceState(installed = false, stub = false) shouldBe SourceState.UNKNOWN
    }

    @Test
    fun `of two series naming one folder, the library one wins, then the older`() {
        val older = notInLibrary.copy(id = 5)
        val newer = notInLibrary.copy(id = 9)
        ExplorerModel.seriesOf(listOf(newer, library.copy(id = 12), older))?.id shouldBe 12
        ExplorerModel.seriesOf(listOf(newer, older))?.id shouldBe 5
        ExplorerModel.seriesOf(emptyList()) shouldBe null
    }

    private fun series(title: String, bytes: Long, status: ExplorerStatus = ExplorerStatus.NONE) = ExplorerSeries(
        ref = FolderRef("Src", title),
        title = title,
        sourceName = "Src",
        source = SourceState.INSTALLED,
        manga = null,
        status = status,
        chapters = listOf(item(bytes = bytes)),
    )

    @Test
    fun `sorts by size, biggest first, or by name in natural order, and filters by status`() {
        val a = series("Ch 10", 5)
        val b = series("Ch 9", 50, ExplorerStatus.NOT_IN_LIBRARY)
        val c = series("ch 1", 5, ExplorerStatus.UNKNOWN_SOURCE)
        ExplorerModel.sorted(listOf(a, b, c), ExplorerSort.SIZE).map { it.title } shouldBe
            listOf("Ch 9", "ch 1", "Ch 10")
        ExplorerModel.sorted(listOf(a, b, c), ExplorerSort.NAME).map { it.title } shouldBe
            listOf("ch 1", "Ch 9", "Ch 10")
        ExplorerModel.filtered(listOf(a, b, c), setOf(ExplorerStatus.NOT_IN_LIBRARY, ExplorerStatus.UNKNOWN_SOURCE))
            .map { it.title } shouldBe listOf("Ch 9", "ch 1")
        ExplorerModel.filtered(listOf(a, b, c), emptySet(), only = a.ref) shouldBe listOf(a)
    }

    @Test
    fun `a status filter whose chip has gone no longer applies`() {
        val a = series("A", 5)
        val b = series("B", 5, ExplorerStatus.UNKNOWN_SOURCE)
        val c = series("C", 5, ExplorerStatus.NOT_IN_LIBRARY)
        ExplorerModel.chips(listOf(a, b, c)) shouldBe
            setOf(ExplorerStatus.UNKNOWN_SOURCE, ExplorerStatus.NOT_IN_LIBRARY)
        val picked = setOf(ExplorerStatus.UNKNOWN_SOURCE)
        ExplorerModel.activeStatuses(picked, listOf(a, b, c)) shouldBe picked
        // The last unknown-source folder moved away: its chip goes, and so does its filter
        val after = listOf(a, c)
        ExplorerModel.activeStatuses(picked, after) shouldBe emptySet()
        ExplorerModel.filtered(after, ExplorerModel.activeStatuses(picked, after)) shouldBe after
        ExplorerModel.activeStatuses(picked + ExplorerStatus.NOT_IN_LIBRARY, after) shouldBe
            setOf(ExplorerStatus.NOT_IN_LIBRARY)
    }

    @Test
    fun `a size not known yet counts as nothing and marks the series`() {
        val s = series("X", 5).let { it.copy(chapters = it.chapters + item(bytes = -1)) }
        s.bytes shouldBe 5
        s.sizeKnown shouldBe false
    }
}
