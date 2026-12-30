package neiro.uploads

import io.kotest.matchers.shouldBe
import neiro.downloads.KeptRow
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter

class ChapterListCountsTest {

    private fun chapter(id: Long, number: Double, vararg groups: String, order: Long = id) = Chapter.create().copy(
        id = id,
        number = number.toString(),
        scanlators = groups.toList(),
        sourceOrder = order,
    )

    @Test
    fun `unread migrated rows, still to match, don't count`() {
        val chapters = listOf(
            chapter(1, 1.0, "Alpha").copy(url = "/new/1"),
            chapter(2, 2.0, "Alpha").copy(url = "/new/2"),
            chapter(12, 2.0, "Beta").copy(url = "/old/2"),
            chapter(13, 1.0, "Beta").copy(url = "/old/1", read = true),
            chapter(14, 40.5, "Beta").copy(url = "/old/40.5"),
            chapter(15, 3.0, "Beta").copy(url = "/gone/3"),
            chapter(4, 4.0, "Hidden").copy(url = "/new/4"),
        )
        val kept = mapOf(
            "/old/2" to KeptRow(origin = "Northwind"),
            "/old/1" to KeptRow(origin = "Northwind"),
            "/old/40.5" to KeptRow(origin = "Northwind"),
            // Not on source: always counted
            "/gone/3" to KeptRow(),
        )
        // The side story 40.5 too, though nothing listed has its number
        ChapterListCounts.counted(chapters, setOf("Hidden"), kept).map { it.id } shouldBe listOf(1L, 2L, 13L, 15L)
        ChapterListCounts.counted(chapters, emptySet(), emptyMap()).size shouldBe 7
    }
}
