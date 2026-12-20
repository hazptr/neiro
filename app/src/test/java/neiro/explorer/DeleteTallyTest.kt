package neiro.explorer

import io.kotest.matchers.shouldBe
import neiro.downloads.FolderRef
import neiro.migration.MoveKind
import neiro.migration.MoveProgress
import org.junit.jupiter.api.Test

class DeleteTallyTest {

    private val northwind = FolderRef("Northwind (EN)", "Ember Peak")
    private val driftwood = FolderRef("Driftwood Press (EN)", "Far Harbor")

    private fun series(ref: FolderRef, vararg chapters: Pair<String, Long>) = ExplorerSeries(
        ref,
        ref.series,
        ref.source,
        SourceState.UNKNOWN,
        null,
        ExplorerStatus.UNKNOWN_SOURCE,
        chapters.map { (file, bytes) -> ExplorerChapter(file, null, ExplorerStatus.NONE, bytes) },
    )

    private val ember = series(northwind, "Ch 1.cbz" to 100, "Ch 2.cbz" to 200, "Ch 3" to 300)
    private val harbor = series(driftwood, "Chapter 1" to 1_000, "Chapter 2" to 2_000)

    @Test
    fun `Counts every entry asked for, the bytes of the deleted ones, and the rest as not deleted`() {
        val tally = DeleteTally(listOf(ExplorerSelection(ember), ExplorerSelection(harbor)))
        tally.progress() shouldBe MoveProgress(0, 5, MoveKind.DELETE, 0)

        tally.marked(ExplorerEntry.of(northwind, "Ch 1.cbz"), gone = true)
        // The index may name an archive without its extension, the disk with it
        tally.marked(ExplorerEntry.of(northwind, "ch 2"), gone = true)
        tally.marked(ExplorerEntry.of(northwind, "Ch 3"), gone = false)
        tally.progress() shouldBe MoveProgress(3, 5, MoveKind.DELETE, 300)

        // The folder showed Ch 3 gone after all (a delete that failed part way)
        tally.marked(ExplorerEntry.of(northwind, "Ch 3"), gone = true)
        tally.progress() shouldBe MoveProgress(3, 5, MoveKind.DELETE, 600)

        tally.marked(ExplorerEntry.of(driftwood, "Chapter 1"), gone = true)
        // Nothing marked Chapter 2: settling the folder makes it done, not deleted
        tally.settle(driftwood)
        tally.progress() shouldBe MoveProgress(5, 5, MoveKind.DELETE, 1_600)
        tally.deleted shouldBe 4
        tally.failed shouldBe 1
        tally.freed shouldBe 1_600
    }

    @Test
    fun `An entry counts once, and entries not asked for don't count`() {
        val tally = DeleteTally(listOf(ExplorerSelection(ember, ember.chapters.take(1))))
        tally.marked(ExplorerEntry.of(northwind, "Ch 1.cbz"), gone = true)
        tally.marked(ExplorerEntry.of(northwind, "Ch 1.cbz"), gone = true)
        // Once gone, a later failed call on it (the file was already gone) doesn't bring it back
        tally.marked(ExplorerEntry.of(northwind, "Ch 1.cbz"), gone = false)
        tally.marked(ExplorerEntry.of(northwind, "Ch 2.cbz"), gone = true)
        tally.marked(ExplorerEntry.of(driftwood, "Ch 1.cbz"), gone = true)
        tally.progress() shouldBe MoveProgress(1, 1, MoveKind.DELETE, 100)
        tally.deleted shouldBe 1
        tally.failed shouldBe 0
    }

    @Test
    fun `Bytes freed are unknown while a size is, the counts still go`() {
        val unknown = series(northwind, "Ch 1.cbz" to 100, "Ch 2.cbz" to -1)
        val tally = DeleteTally(listOf(ExplorerSelection(unknown)))
        tally.sizeKnown shouldBe false
        tally.marked(ExplorerEntry.of(northwind, "Ch 1.cbz"), gone = true)
        tally.marked(ExplorerEntry.of(northwind, "Ch 2.cbz"), gone = false)
        tally.progress() shouldBe MoveProgress(2, 2, MoveKind.DELETE, -1)
        tally.freed shouldBe -1
        tally.deleted shouldBe 1
        tally.failed shouldBe 1
    }

    @Test
    fun `Nothing done yet counts as not deleted`() {
        val tally = DeleteTally(listOf(ExplorerSelection(harbor)))
        tally.deleted shouldBe 0
        tally.failed shouldBe 2
    }
}
