package neiro.story

import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.ui.manga.ChapterList
import eu.kanade.tachiyomi.ui.manga.MangaViewModel
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import mihon.core.common.MangaOrdinal
import neiro.chapters.ChapterSheetState
import neiro.chapters.GroupsSummary
import neiro.preview.ChapterLanguage
import neiro.preview.ChapterLanguageDisplay
import neiro.uploads.ChapterListFilter
import neiro.uploads.ChapterUploads
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.TriState
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ContentAccess
import tachiyomi.domain.manga.model.Manga
import java.util.Locale

/** What the language line and the filtered line go by. */
class ChapterLinesTest {

    private fun words(vararg hidden: String, languages: List<String> = listOf("English", "French", "Spanish")) =
        ChapterSheetState(
            unread = TriState.ENABLED_IS,
            downloaded = TriState.DISABLED,
            downloadedLocked = false,
            bookmarked = TriState.DISABLED,
            languages = languages.map { ChapterLanguage(it.take(2).lowercase(), it.take(2)) to it },
            hiddenLanguages = hidden.toSet(),
            groups = GroupsSummary(ChapterUploads.Mode.ALL_UPLOADS, shown = 1, total = 1),
            groupRows = null,
            hiddenGroups = emptySet(),
            groupsOwnChoice = false,
            sorting = Manga.CHAPTER_SORTING_NUMBER,
            sortDescending = true,
            fromPlace = false,
            displayMode = Manga.CHAPTER_DISPLAY_NAME,
            languageDisplay = ChapterLanguageDisplay.NAME,
            thumbnails = false,
        ).let { it.languageWords("All languages", "Languages", "${it.languagesHidden} hidden") }

    @Test
    fun `the language line names what is listed and counts the rest`() {
        words() shouldBe ("All languages" to "3")
        words("fr", "sp") shouldBe ("English" to "2 hidden")
        words("sp") shouldBe ("English, French" to "1 hidden")
        words("en", "fr", "sp") shouldBe ("Languages" to "3 hidden")
        words("en", languages = listOf("English")) shouldBe ("Languages" to "1 hidden")
        // Hidden once, and no longer among the chapters
        words("ja") shouldBe ("All languages" to "3")
    }

    private fun chapter(id: Long, number: Int, language: String, read: Boolean) = ChapterList.Item(
        Chapter.create().copy(
            id = id,
            url = "/$id",
            number = MangaOrdinal.parse("$number"),
            language = language,
            scanlators = listOf("Group $id"),
            read = read,
        ),
        Download.State.NOT_DOWNLOADED,
    )

    private fun series(
        flags: Long = 0,
        hidden: Set<String> = emptySet(),
        mode: ChapterUploads.Mode = ChapterUploads.Mode.ALL_UPLOADS,
        locked: TriState = TriState.DISABLED,
    ) = MangaViewModel.State.Success(
        manga = Manga.create().copy(id = 1, source = 7, chapterFlags = flags),
        source = mockk(),
        sourceName = "",
        isFromSource = true,
        chapters = listOf(
            chapter(1, 1, "en", read = true),
            chapter(2, 1, "en", read = true),
            chapter(3, 1, "fr", read = true),
            chapter(4, 2, "en", read = true),
            chapter(5, 3, "en", read = false),
            chapter(6, 3, "fr", read = false).let {
                it.copy(chapter = it.chapter.copy(contentAccess = ContentAccess.Locked))
            },
        ),
        availableScanlators = emptySet(),
        excludedScanlators = emptySet(),
        listFilter = ChapterListFilter.Settings.from(hidden, mode, order = emptyList()) { emptySet() }
            .copy(locked = locked),
    )

    @Test
    fun `hidden languages are no filter, whatever they leave`() {
        listOf(setOf("fr"), setOf("en", "fr")).forEach {
            series(hidden = it).filterActive shouldBe false
            series(hidden = it).filteredOut shouldBe 0
        }
    }

    @Test
    fun `filtered counts what the filters hide, not hidden languages and other uploads`() {
        val unread = Manga.CHAPTER_SHOW_UNREAD
        series(unread).filterActive shouldBe true
        series(unread).filteredOut shouldBe 4
        series(unread, hidden = setOf("fr")).filteredOut shouldBe 3
        series(unread, hidden = setOf("fr"), mode = ChapterUploads.Mode.ONE_PER_CHAPTER).filteredOut shouldBe 2
        series(Manga.CHAPTER_SHOW_READ, hidden = setOf("fr")).filteredOut shouldBe 1
    }

    @Test
    fun `the Locked filter is a filter`() {
        val without = series(locked = TriState.ENABLED_NOT)
        without.filterActive shouldBe true
        without.filteredOut shouldBe 1
        series(locked = TriState.ENABLED_IS).processedChapters.map { it.id } shouldBe listOf(6L)
    }

    @Test
    fun `hidden chapters count as the list would have them`() {
        val uploads = listOf("1" to "a", "1" to "b", "2" to "a").mapIndexed { index, (number, group) ->
            Chapter.create().copy(id = index + 1L, number = MangaOrdinal.parse(number), scanlators = listOf(group))
        }
        chaptersIn(uploads, ChapterUploads.Mode.ONE_PER_CHAPTER) shouldBe 2
        chaptersIn(uploads, ChapterUploads.Mode.ALL_UPLOADS) shouldBe 3
    }

    @Test
    fun `a started chapter says its page in every row, a percentage only without one`() {
        // Where reading goes on, the one whose share is known, and another
        readTo("Page: 4", share = 0.09f, Locale.US) shouldBe "Page: 4"
        readTo("Page: 4", share = 0f, Locale.US) shouldBe "Page: 4"
        readTo(null, share = 0.09f, Locale.US) shouldBe "9%"
        readTo(null, share = 0f, Locale.US) shouldBe null
    }
}
