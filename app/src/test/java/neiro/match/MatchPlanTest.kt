package neiro.match

import io.kotest.matchers.shouldBe
import neiro.downloads.KeptRow
import neiro.downloads.MatchedRow
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter

class MatchPlanTest {

    private fun chapter(id: Long, url: String) = Chapter.create().copy(id = id, url = url, name = "Chapter $id")

    private val row1 = chapter(1, "/old/1#7")
    private val row2 = chapter(2, "/old/2#7")
    private val kept = chapter(3, "/gone")
    private val listed1 = chapter(11, "/c1")
    private val listed2 = chapter(12, "/c2")
    private val chapters = listOf(row1, row2, kept, listed1, listed2)
    private val records = mapOf(
        row1.url to KeptRow(origin = "Northwind"),
        row2.url to KeptRow(origin = "Northwind"),
        kept.url to KeptRow(),
    )
    private val files = mapOf(row1.url to "Alpha_Chapter 1_abc.cbz", row2.url to "Alpha_Chapter 2_def")

    private fun plan(
        pairs: List<Pair<Long, Long>>,
        records: Map<String, KeptRow> = this.records,
        files: Map<String, String> = this.files,
    ) = MatchPlan.of(pairs, chapters, records, { files[it.url] }) { chapter, cbz ->
        "Beta_${chapter.name}" + if (cbz) ".cbz" else ""
    }

    @Test
    fun `each row's file goes onto its chapter's name, the row matched once it's there`() {
        val planned = plan(listOf(1L to 11L, 2L to 12L))
        planned.notMatched shouldBe 0
        planned.files.map { Triple(it.original, it.final, it.match) } shouldBe listOf(
            Triple("Alpha_Chapter 1_abc.cbz", "Beta_Chapter 11.cbz", MatchedRow(row1.url, listed1.url)),
            Triple("Alpha_Chapter 2_def", "Beta_Chapter 12", MatchedRow(row2.url, listed2.url)),
        )
        planned.files.all { it.row == null } shouldBe true
    }

    @Test
    fun `a row gone since the sheet opened is left out, not counted`() {
        val planned = plan(listOf(1L to 11L, 99L to 12L), records = records - row2.url)
        planned.files.size shouldBe 1
        planned.notMatched shouldBe 0
        // Row 2 is no longer a migrated row (merged by a refresh meanwhile): left out too
        plan(listOf(2L to 12L), records = records - row2.url).let {
            it.files shouldBe emptyList()
            it.notMatched shouldBe 0
        }
    }

    @Test
    fun `a chapter downloaded, not listed or taken since, or a file gone, is not matched`() {
        plan(listOf(1L to 11L), files = files + (listed1.url to "Beta_Chapter 11.cbz")).notMatched shouldBe 1
        plan(listOf(1L to 3L)).notMatched shouldBe 1
        plan(listOf(1L to 404L)).notMatched shouldBe 1
        plan(listOf(1L to 11L), files = files - row1.url).notMatched shouldBe 1
        plan(listOf(1L to 11L, 2L to 11L)).let {
            it.files.size shouldBe 1
            it.notMatched shouldBe 1
        }
    }

    @Test
    fun `Match to chapter sends one row, the others stay as they are`() {
        val planned = plan(listOf(2L to 11L))
        planned.notMatched shouldBe 0
        planned.files.map { it.original to it.match } shouldBe
            listOf("Alpha_Chapter 2_def" to MatchedRow(row2.url, listed1.url))
        // A row that kept its file under the chapter's name (the chapter left, then came back) goes in place
        plan(listOf(1L to 11L), files = files + (row1.url to "Beta_Chapter 11.cbz")).files.single().let {
            it.original shouldBe it.final
        }
    }
}
