package neiro.downloads

import io.kotest.matchers.shouldBe
import io.mockk.mockk
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter

class ToLocalPlanTest {

    @Test
    fun `downloads keep their names in Local's folder, a taken name gets a number`() {
        val finals = ToLocalPlan.finals(
            DownloadIndex(mockk()).taken(
                "a/b",
                listOf("Alpha_Chapter 1.cbz", "Alpha_Chapter 2", "Alpha_Chapter 3.cbz", "alpha_chapter 3"),
                Wanted.All(null),
                owners = emptySet(),
            ),
            there = listOf("ALPHA_CHAPTER 1", "cover.jpg", "Alpha_Chapter 2 (2)"),
        )
        finals shouldBe mapOf(
            // A folder and an archive of one name are one chapter to the storage
            "Alpha_Chapter 1.cbz" to "Alpha_Chapter 1 (2).cbz",
            "Alpha_Chapter 2" to "Alpha_Chapter 2",
            "Alpha_Chapter 3.cbz" to "Alpha_Chapter 3.cbz",
            "alpha_chapter 3" to "alpha_chapter 3 (2)",
        )
        ToLocalPlan.moves(finals).map { it.row } shouldBe listOf(null, null, null, null)
    }

    private fun chapter(id: Long, read: Boolean = false, bookmark: Boolean = false, page: Int = 0) =
        Chapter.create().copy(id = id, url = "/c/$id", read = read, bookmark = bookmark, lastPageRead = page)

    @Test
    fun `the end carries each download's state under its final name, nothing for a chapter without any`() {
        val end = ToLocalPlan.end(
            folder = "Ember Peak",
            finals = mapOf("a.cbz" to "a (2).cbz", "b.cbz" to "b.cbz", "c.cbz" to "c.cbz", "d.cbz" to "d.cbz"),
            chapters = mapOf(
                "a.cbz" to chapter(1, read = true),
                "b.cbz" to chapter(2),
                "c.cbz" to chapter(3, page = 7),
            ),
        )
        end shouldBe LocalEnd(
            "Ember Peak",
            listOf(LocalChapterState("a (2).cbz", true, false, 0), LocalChapterState("c.cbz", false, false, 7)),
        )
    }

    @Test
    fun `Local's chapters take their files' states by URL, only ever more read`() {
        val end = LocalEnd(
            "Ember Peak",
            listOf(
                LocalChapterState("a.cbz", read = true, bookmark = true, lastPageRead = 0),
                LocalChapterState("b", read = false, bookmark = false, lastPageRead = 5),
                LocalChapterState("c.cbz", read = false, bookmark = false, lastPageRead = 5),
                LocalChapterState("gone.cbz", read = true, bookmark = false, lastPageRead = 0),
            ),
        )
        val local = listOf(
            Chapter.create().copy(id = 10, url = "Ember Peak/a.cbz"),
            Chapter.create().copy(id = 11, url = "Ember Peak/b"),
            // Already further on: left alone
            Chapter.create().copy(id = 12, url = "Ember Peak/c.cbz", lastPageRead = 9),
            Chapter.create().copy(id = 13, url = "Other/a.cbz"),
        )
        val updates = ToLocalPlan.updates(end, local).associateBy { it.id }
        updates.keys shouldBe setOf(10L, 11L)
        updates.getValue(10).read shouldBe true
        updates.getValue(10).bookmark shouldBe true
        updates.getValue(11).lastPageRead shouldBe 5
        updates.getValue(11).read shouldBe null
    }
}
