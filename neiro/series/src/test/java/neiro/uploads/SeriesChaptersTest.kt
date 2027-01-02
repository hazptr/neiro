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

    @Test
    fun `the same chapter in the reader is one of the same number, unless both name a volume and it isn't the same`() {
        fun Chapter.of(volume: String) = copy(volume = MangaOrdinal.parse(volume))
        val read = chapter(1, "7").of("2")
        val others = listOf(
            read,
            chapter(2, "7", "B"),
            chapter(3, "7").copy(name = "Chapter 7 part 2"),
            chapter(4, "7").of("2"),
            chapter(5, "7").of("3"),
            chapter(6, "7.1"),
            chapter(7, "8"),
        )
        // What is marked as read, and deleted, with it
        SameNumber.others(others, read).map { it.id } shouldBe listOf(2L, 3L, 4L)
        val without = Chapter.create().copy(id = 8)
        SameNumber.others(listOf(without, without.copy(id = 9)), without) shouldBe emptyList()
    }
}
