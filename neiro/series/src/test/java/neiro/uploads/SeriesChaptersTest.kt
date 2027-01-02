package neiro.uploads

import io.kotest.matchers.shouldBe
import mihon.core.common.MangaOrdinal
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.TriState
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ContentAccess
import tachiyomi.domain.manga.model.Manga

/** What the reader goes through, by what the user set. */
class SeriesChaptersTest {

    private val byNumber = Manga.create().copy(chapterFlags = Manga.CHAPTER_SORTING_NUMBER)

    private fun chapter(id: Long, number: String = "$id", group: String = "A") = Chapter.create().copy(
        id = id,
        url = "/$id",
        name = "Chapter $number",
        number = MangaOrdinal.parse(number),
        scanlators = listOf(group),
    )

    private fun settings(locked: TriState = TriState.DISABLED) =
        ChapterListFilter.Settings(emptySet(), ChapterUploads.Mode.ALL_UPLOADS, emptyList(), emptySet())
            .copy(locked = locked)

    private fun reading(
        chapters: List<Chapter>,
        opened: Chapter,
        rules: ReadingRules,
        manga: Manga = byNumber,
        settings: ChapterListFilter.Settings = settings(),
        downloaded: Set<Long> = emptySet(),
    ) = SeriesChapters.reading(manga, chapters, settings, downloaded, opened, rules).map { it.id }

    private val five = (1L..5L).map { chapter(it).copy(read = it <= 3) }

    @Test
    fun `the chapter opened stays in its place, whatever is skipped`() {
        reading(five, five[1], ReadingRules(skipsRead = true)) shouldBe listOf(2L, 4L, 5L)
        reading(five, five[1], ReadingRules(onlyDownloaded = true), downloaded = setOf(1, 5)) shouldBe
            listOf(1L, 2L, 5L)
        // From a group the user hid
        reading(five - five[2], five[2], ReadingRules()) shouldBe listOf(1L, 2L, 3L, 4L, 5L)
    }

    @Test
    fun `it goes by the page's filters only when it skips filtered ones`() {
        val unread = byNumber.copy(chapterFlags = byNumber.chapterFlags or Manga.CHAPTER_SHOW_UNREAD)
        reading(five, five[4], ReadingRules(), unread) shouldBe listOf(1L, 2L, 3L, 4L, 5L)
        reading(five, five[4], ReadingRules(skipsFiltered = true), unread) shouldBe listOf(4L, 5L)
        val locked = five.map { if (it.id in 2L..3L) it.copy(contentAccess = ContentAccess.Locked) else it }
        val withoutLocked = settings(TriState.ENABLED_NOT)
        reading(locked, locked[1], ReadingRules(), settings = withoutLocked) shouldBe listOf(1L, 2L, 3L, 4L, 5L)
        reading(locked, locked[1], ReadingRules(skipsFiltered = true), settings = withoutLocked) shouldBe
            listOf(1L, 2L, 4L, 5L)
    }

    @Test
    fun `skipping duplicates stays with the group being read`() {
        val uploads = listOf(chapter(1), chapter(11, "1", "B"), chapter(2), chapter(12, "2", "B"), chapter(3))
        reading(uploads, uploads[1], ReadingRules(skipsDuplicates = true)) shouldBe listOf(11L, 12L, 3L)
        reading(uploads, uploads[1], ReadingRules()) shouldBe listOf(1L, 11L, 2L, 12L, 3L)
    }

    @Test
    fun `downloaded ahead are the unread ones from the next chapter on`() {
        fun ahead(next: Chapter) =
            SeriesChapters.ahead(byNumber, five, settings(), next, skipsDuplicates = false).map { it.id }
        ahead(five[4]) shouldBe listOf(5L)
        ahead(five[3]) shouldBe listOf(4L, 5L)
        // Reading it again: where the unread ones start
        ahead(five[0]) shouldBe listOf(4L, 5L)
    }

    private fun named(id: Long, name: String, group: String, number: String = "12") =
        chapter(id, number, group).copy(name = name)

    private fun duplicates(vararg chapters: Chapter) =
        Duplicates(chapters.toList(), emptySet()).others(chapters.first()).map { it.id }

    @Test
    fun `the uploads of a chapter by other groups are read and deleted with it, whatever their titles`() {
        duplicates(
            named(1, "Chapter 12: A Special Storm", "A"),
            named(2, "Ch. 12", "B"),
            named(3, "", "C"),
            named(4, "Vol. 2 Ch. 12 - The Tempest", "D"),
            named(5, "Chapter 13", "B", number = "13"),
        ) shouldBe listOf(2L, 3L, 4L)
    }

    @Test
    fun `a part, an extra, another season or volume under the same number isn't`() {
        duplicates(named(1, "Chapter 12 Part 1", "A"), named(2, "Chapter 12 Part 2", "A")) shouldBe emptyList()
        duplicates(named(1, "Chapter 12 Part 1", "A"), named(2, "Chapter 12 Part 2", "B")) shouldBe emptyList()
        duplicates(named(1, "Chapter 12", "A"), named(2, "Chapter 12 Extra", "B")) shouldBe emptyList()
        duplicates(named(1, "Chapter 12", "A"), named(2, "Extra: At the Beach", "B")) shouldBe emptyList()
        duplicates(named(1, "Season 1 Ep. 12", "A"), named(2, "S2 Ep. 12", "B")) shouldBe emptyList()
        duplicates(named(1, "Ep. 12", "A"), named(2, "[Season 2] Ep. 12", "B")) shouldBe emptyList()
        duplicates(named(1, "Vol. 1 Ch. 12", "A"), named(2, "Vol. 2 Ch. 12", "B")) shouldBe emptyList()
        // A second season that is named in nothing but its numbers
        duplicates(
            named(1, "Chapter 1", "A", "1").copy(sourceOrder = 9),
            named(2, "Chapter 1", "A", "1").copy(sourceOrder = 1),
            named(3, "Chapter 1: Home", "B", "1"),
        ) shouldBe emptyList()
        duplicates(named(1, "", "A").copy(number = null), named(2, "", "B").copy(number = null)) shouldBe emptyList()
    }

    @Test
    fun `skipping duplicates doesn't skip a second part`() {
        val parts = listOf(
            named(1, "Chapter 12 Part 1", "A"),
            named(2, "Chapter 12 Part 1", "B"),
            named(3, "Chapter 12 Part 2", "A"),
        )
        reading(parts, parts[0], ReadingRules(skipsDuplicates = true)) shouldBe listOf(1L, 3L)
    }
}
