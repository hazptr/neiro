package neiro.uploads

import io.kotest.matchers.shouldBe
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
}
