package neiro.uploads

import io.kotest.matchers.shouldBe
import neiro.downloads.KeptRow
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter

class ChapterUploadsTest {

    private fun chapter(id: Long, number: Double, vararg groups: String, order: Long = id) = Chapter.create().copy(
        id = id,
        number = number.toString(),
        scanlators = groups.toList(),
        sourceOrder = order,
    )

    @Test
    fun `an upload's groups are the source's list, never split`() {
        ChapterUploads.groupsOf(chapter(1, 1.0, "Alpha, Beta")) shouldBe listOf("Alpha, Beta")
        ChapterUploads.groupsOf(chapter(1, 1.0, "Alpha", "Beta")) shouldBe listOf("Alpha", "Beta")
        ChapterUploads.groupsOf(chapter(1, 1.0)) shouldBe emptyList()
        ChapterUploads.filterGroupsOf(chapter(1, 1.0)) shouldBe listOf(ChapterUploads.UNKNOWN)
    }

    @Test
    fun `settings lists are trimmed, deduplicated case-insensitively, in order`() {
        ChapterUploads.distinctGroups(listOf(" Beta ", "alpha", "", "ALPHA ", "Gamma, Delta")) shouldBe
            listOf("Beta", "alpha", "Gamma, Delta")
    }

    @Test
    fun `an upload is excluded only when all its groups are, as in Mihon`() {
        val joint = chapter(1, 1.0, "Alpha", "Beta")
        ChapterUploads.isExcluded(joint, setOf("Alpha")) shouldBe false
        ChapterUploads.isExcluded(joint, setOf("Alpha", "Beta")) shouldBe true
        ChapterUploads.isExcluded(chapter(2, 1.0), setOf(ChapterUploads.UNKNOWN)) shouldBe true
        ChapterUploads.isExcluded(chapter(2, 1.0), setOf("Alpha")) shouldBe false
        ChapterUploads.isExcluded(joint, emptySet()) shouldBe false
    }

    @Test
    fun `seeding excludes each blocked group once, by the source's spelling`() {
        val chapters = listOf(
            chapter(1, 1.0, "Beta"),
            chapter(2, 2.0, "Gamma"),
            chapter(3, 3.0, "Beta"),
            chapter(4, 4.0, "Delta"),
            chapter(5, 5.0),
            chapter(6, 6.0, "Alpha", "Beta"),
            chapter(7, 7.0, "Epsilon, Zeta"),
        )
        ChapterUploads.groupsToSeed(chapters, listOf(" beta ", "delta"), emptySet()) shouldBe setOf("Beta", "Delta")
        // A comma is part of a name
        ChapterUploads.groupsToSeed(chapters, listOf("epsilon"), emptySet()) shouldBe emptySet()
        ChapterUploads.groupsToSeed(chapters, listOf("Epsilon, Zeta"), emptySet()) shouldBe setOf("Epsilon, Zeta")
        // Already seeded (the user may have let it back in): not again
        ChapterUploads.groupsToSeed(chapters, listOf("beta", "delta"), setOf("Beta")) shouldBe setOf("Delta")
        ChapterUploads.groupsToSeed(chapters, emptyList(), emptySet()) shouldBe emptySet()
    }

    @Test
    fun `a joint upload with one blocked group stays, one with every group blocked goes`() {
        val chapters = listOf(chapter(1, 1.0, "Alpha", "Beta"), chapter(2, 2.0, "Alpha", "Gamma"))
        val excluded = ChapterUploads.groupsToSeed(chapters, listOf("alpha", "gamma"), emptySet())
        excluded shouldBe setOf("Alpha", "Gamma")
        chapters.filterNot { ChapterUploads.isExcluded(it, excluded) }.map { it.id } shouldBe listOf(1L)
    }

    @Test
    fun `ranking follows the preferred list, unknown groups last`() {
        val preferred = listOf("Beta", "Alpha")
        ChapterUploads.preferenceRank(listOf("alpha"), preferred) shouldBe 1
        ChapterUploads.preferenceRank(listOf("Gamma", "BETA"), preferred) shouldBe 0
        ChapterUploads.preferenceRank(listOf("Gamma"), preferred) shouldBe 2
    }

    @Test
    fun `one per chapter keeps the preferred group, else the site's first, and every unnumbered chapter`() {
        val chapters = listOf(
            chapter(1, 2.0, "Alpha", order = 0),
            chapter(2, 2.0, "Beta", order = 1),
            chapter(3, 1.0, "Gamma", order = 2),
            chapter(4, 1.0, "Alpha", order = 3),
            chapter(5, -1.0, "Alpha", order = 4),
            chapter(6, -1.0, "Beta", order = 5),
        )
        ChapterUploads.onePerChapter(chapters, { it }, listOf("beta")).map { it.id } shouldBe listOf(2L, 3L, 5L, 6L)
        ChapterUploads.onePerChapter(chapters, { it }, emptyList()).map { it.id } shouldBe listOf(1L, 3L, 5L, 6L)
    }

    @Test
    fun `a joint upload ranks by its most preferred group`() {
        val chapters = listOf(
            chapter(1, 1.0, "Gamma", order = 0),
            chapter(2, 1.0, "Alpha", "Beta", order = 1),
            chapter(3, 1.0, "Beta", order = 2),
        )
        ChapterUploads.onePerChapter(chapters, { it }, listOf("alpha", "beta")).map { it.id } shouldBe listOf(2L)
        ChapterUploads.onePerChapter(chapters, { it }, listOf("beta")).map { it.id } shouldBe listOf(2L)
        ChapterUploads.onePerChapter(chapters, { it }, listOf("gamma")).map { it.id } shouldBe listOf(1L)
    }

    @Test
    fun `a title's order can rank uploads without a group`() {
        val chapters = listOf(chapter(1, 1.0, "Alpha", order = 0), chapter(2, 1.0, order = 1))
        ChapterUploads.onePerChapter(chapters, { it }, listOf(ChapterUploads.UNKNOWN)).map { it.id } shouldBe
            listOf(2L)
    }

    @Test
    fun `one per chapter keeps the chapter being opened`() {
        val chapters = listOf(chapter(1, 2.0, "Alpha", order = 0), chapter(2, 2.0, "Beta", order = 1))
        ChapterUploads.onePerChapter(chapters, { it }, listOf("alpha"), keepId = 2L).map { it.id } shouldBe listOf(2L)
    }

    @Test
    fun `a listed upload wins over a kept one at the same place`() {
        // A kept chapter takes the order of its listed neighbour of the same number
        val kept = chapter(1, 2.0, "Alpha", order = 3)
        val listed = chapter(2, 2.0, "Alpha", order = 3)
        val notOnSource = { chapter: Chapter -> chapter.id == 1L }
        listOf(listOf(kept, listed), listOf(listed, kept)).forEach { chapters ->
            ChapterUploads.onePerChapter(chapters, { it }, emptyList(), notOnSource = notOnSource)
                .map { it.id } shouldBe listOf(2L)
        }
        // A better ranked group still wins, kept or not
        ChapterUploads.onePerChapter(
            listOf(kept, chapter(3, 2.0, "Beta", order = 3)),
            { it },
            listOf("alpha"),
            notOnSource = notOnSource,
        ).map { it.id } shouldBe listOf(1L)
    }

    @Test
    fun `a group order seeded from downloads puts the group with the most first, then the preferred ones`() {
        val downloads = (1..20).map { chapter(it.toLong(), it.toDouble(), "Alpha") } +
            (21..23).map { chapter(it.toLong(), it.toDouble(), "Beta Scans") } +
            chapter(24, 24.0, " alpha ", "Gamma")
        ChapterUploads.orderFromDownloads(downloads, listOf("Delta", "gamma")) shouldBe
            listOf("Alpha", "Beta Scans", "Gamma", "Delta")
        ChapterUploads.orderFromDownloads(emptyList(), emptyList()) shouldBe emptyList()
        ChapterUploads.orderFromDownloads(listOf(chapter(1, 1.0)), listOf("Delta")) shouldBe listOf("Delta")
    }

    @Test
    fun `unread migrated rows count only when the source lists no chapter of their number`() {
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
        // The unread row of chapter 2 is still to merge; the side story 40.5 has nothing to merge with
        ChapterListCounts.counted(chapters, setOf("Hidden"), kept).map { it.id } shouldBe listOf(1L, 2L, 13L, 14L, 15L)
        ChapterListCounts.counted(chapters, emptySet(), emptyMap()).size shouldBe 7
    }
}
