package neiro.migration

import io.kotest.matchers.shouldBe
import mihon.core.common.MangaOrdinal
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter

class MigrationPlanTest {

    private fun chapter(
        id: Long,
        number: String?,
        vararg groups: String,
        name: String = "Chapter $number",
        order: Long = id,
        volume: String? = null,
        language: String? = null,
    ) = Chapter.create().copy(
        id = id,
        url = "/c/$id",
        name = name,
        number = number?.let(MangaOrdinal::parse),
        volume = volume?.let(MangaOrdinal::parse),
        language = language,
        scanlators = groups.toList(),
        sourceOrder = order,
    )

    private fun run(from: Int, to: Int, firstId: Long, group: String) =
        (from..to).map { chapter(firstId + it, "$it", group, order = (firstId + it)) }

    private fun plan(
        old: List<Chapter>,
        targets: List<Chapter>,
        downloaded: Set<Long> = emptySet(),
        oldLanguage: String? = "en",
        targetLanguage: String? = "en",
    ) = MigrationPlan.of(old, targets, downloaded, oldLanguage, targetLanguage)

    @Test
    fun `exact matches merge, everything else comes as a row`() {
        // Ember Peak: Alpha 1-40 on the old side; the new side has Alpha only up to 20
        val old = run(1, 40, 0, "Alpha")
        val targets = run(1, 20, 100, "Alpha") + run(21, 30, 200, "AlphaXYZ") + run(31, 40, 300, "AlphaABC")
        val plan = plan(old, targets)
        plan.merges.map { (from, to) -> from.id to to.id } shouldBe (1L..20L).map { it to it + 100 }
        plan.rows.map { it.id } shouldBe (21L..40L).toList()
    }

    @Test
    fun `a clean migration merges every download`() {
        val old = run(1, 10, 0, "Gamma")
        val plan = plan(old, run(1, 10, 100, "Gamma"))
        plan.merges.size shouldBe 10
        plan.rows shouldBe emptyList()
    }

    @Test
    fun `a target that is downloaded already takes nothing, the download comes as a row`() {
        val old = run(1, 3, 0, "Alpha")
        val targets = run(1, 3, 100, "Alpha")
        val plan = plan(old, targets, downloaded = setOf(102L))
        plan.merges.keys.map { it.id } shouldBe listOf(1L, 3L)
        plan.rows.map { it.id } shouldBe listOf(2L)
        // That download may be this one, from an earlier run
        plan.onDownloaded.map { (from, to) -> from.id to to.id } shouldBe listOf(2L to 102L)
    }

    @Test
    fun `two old downloads of one target both come as rows`() {
        val old = listOf(chapter(1, "5", "Alpha"), chapter(2, "5", "Alpha", name = "Ch. 5"))
        val plan = plan(old, listOf(chapter(11, "5", "Alpha")))
        plan.merges shouldBe emptyMap()
        plan.rows.map { it.id } shouldBe listOf(1L, 2L)
    }

    @Test
    fun `two candidates for one download is no exact match`() {
        val old = listOf(chapter(1, "5", "Alpha"))
        val plan = plan(old, listOf(chapter(11, "5", "Alpha"), chapter(12, "5", "Alpha", name = "Ch. 5")))
        plan.merges shouldBe emptyMap()
        plan.rows shouldBe old
    }

    @Test
    fun `a side story, another name or language is never merged`() {
        val old = listOf(
            chapter(1, "41", "Alpha", name = "Side Story - Beach"),
            chapter(2, "2", "Alpha", name = "Chapter 2: Old title"),
            chapter(3, "3", "Alpha"),
        )
        val targets = listOf(
            chapter(11, "41", "Alpha", name = "Side Story - Beach Episode"),
            chapter(12, "2", "Alpha", name = "Chapter 2: New title"),
            chapter(13, "3", "Alpha"),
        )
        plan(old, targets).rows.map { it.id } shouldBe listOf(1L, 2L)
        plan(old, targets, targetLanguage = "es").rows.map { it.id } shouldBe listOf(1L, 2L, 3L)
    }

    @Test
    fun `rows sit next to the new entry's chapter of their number`() {
        // Newest first: the new entry lists 3, 2, 1
        val targets = listOf(
            chapter(13, "3", "Beta", order = 0),
            chapter(12, "2", "Beta", order = 1),
            chapter(11, "1", "Beta", order = 2),
        )
        val old = listOf(
            chapter(4, "3", "Alpha", order = 0),
            chapter(5, null, "Alpha", name = "Omake", order = 1),
            chapter(6, "2", "Alpha", order = 2),
        )
        MigrationPlan.rowOrder(old[0], old, targets) shouldBe 0
        MigrationPlan.rowOrder(old[2], old, targets) shouldBe 1
        // Unnumbered: next to the numbered download above it
        MigrationPlan.rowOrder(old[1], old, targets) shouldBe 0
        // Nothing numbered anywhere: last
        val bare = listOf(chapter(7, null, name = "Omake"))
        MigrationPlan.rowOrder(bare[0], bare, targets) shouldBe 3
    }

    private fun message(
        placed: Int = 0,
        failed: Int = 0,
        copy: Boolean = false,
        unmatched: Map<Long, Int> = emptyMap(),
    ): String? {
        val counts = DownloadCounts(copy).also {
            it.placed = placed
            it.failed = failed
            it.unmatched += unmatched
        }
        return downloadsMessage(counts) { part, count ->
            when (part) {
                MessagePart.MOVED -> "$count downloads moved"
                MessagePart.COPIED -> "$count downloads copied"
                MessagePart.NOT_MOVED -> "$count downloads not moved"
                MessagePart.NOT_COPIED -> "$count downloads not copied"
                MessagePart.MOVED_SHORT -> "$count moved"
                MessagePart.COPIED_SHORT -> "$count copied"
                MessagePart.UNMATCHED -> "$count unmatched"
            }
        }
    }

    @Test
    fun `the closing message says moved or copied, and what wasn't, never a zero part`() {
        message(placed = 148) shouldBe "148 downloads moved"
        message(placed = 148, failed = 2) shouldBe "148 downloads moved · 2 downloads not moved"
        message(failed = 2) shouldBe "2 downloads not moved"
        message(placed = 10, copy = true) shouldBe "10 downloads copied"
        message(failed = 1, copy = true) shouldBe "1 downloads not copied"
        message() shouldBe null
    }

    @Test
    fun `unmatched rows are said apart, and Review opens the series with the most of them`() {
        message(placed = 148, unmatched = mapOf(1L to 12)) shouldBe "136 moved · 12 unmatched"
        message(placed = 12, failed = 1, unmatched = mapOf(1L to 12)) shouldBe "12 unmatched · 1 downloads not moved"
        message(placed = 20, copy = true, unmatched = mapOf(1L to 5)) shouldBe "15 copied · 5 unmatched"
        val bulk = DownloadCounts(copy = false)
        bulk += DownloadCounts(copy = false).also { it.unmatched[1L] = 3 }
        bulk += DownloadCounts(copy = false).also { it.unmatched[2L] = 9 }
        bulk += DownloadCounts(copy = false)
        bulk.review shouldBe 2L
        DownloadCounts(copy = false).review shouldBe null
    }
}
