package neiro.chapters

import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.runBlocking
import neiro.chapters.ChapterSheetSection.DISPLAY
import neiro.chapters.ChapterSheetSection.GROUPS
import neiro.chapters.ChapterSheetSection.LANGUAGES
import neiro.chapters.ChapterSheetSection.SHOW
import neiro.chapters.ChapterSheetSection.SORT
import neiro.preview.ChapterLanguage
import neiro.preview.ChapterLanguageDisplay
import neiro.series.clearFilters
import neiro.uploads.ChapterUploads
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.TriState
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaUpdate
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.i18n.MR

class ChapterSheetModelTest {

    private val en = ChapterLanguage("en", "en")
    private val es = ChapterLanguage("es-419", "es_419")

    private fun state(
        unread: TriState = TriState.DISABLED,
        downloaded: TriState = TriState.DISABLED,
        downloadedLocked: Boolean = false,
        bookmarked: TriState = TriState.DISABLED,
        languages: List<ChapterLanguage> = listOf(en, es),
        hidden: Set<String> = emptySet(),
        locked: TriState = TriState.DISABLED,
        hasLocked: Boolean = false,
        groups: GroupsSummary = GroupsSummary(ChapterUploads.Mode.ALL_UPLOADS, shown = 2, total = 2),
    ) = ChapterSheetState(
        unread = unread,
        downloaded = downloaded,
        downloadedLocked = downloadedLocked,
        bookmarked = bookmarked,
        languages = languages.map { it to it.tag },
        hiddenLanguages = hidden,
        groups = groups,
        groupRows = null,
        hiddenGroups = emptySet(),
        groupsOwnChoice = false,
        sorting = Manga.CHAPTER_SORTING_SOURCE,
        sortDescending = true,
        fromPlace = false,
        displayMode = Manga.CHAPTER_DISPLAY_NAME,
        languageDisplay = ChapterLanguageDisplay.NAME,
        thumbnails = true,
        locked = locked,
        hasLocked = hasLocked,
    )

    @Test
    fun `nothing set is no filter`() {
        state().activeCount shouldBe 0
    }

    @Test
    fun `each Show filter and hidden groups count once, hidden languages don't`() {
        state(
            unread = TriState.ENABLED_IS,
            downloaded = TriState.ENABLED_NOT,
            bookmarked = TriState.ENABLED_NOT,
            locked = TriState.ENABLED_NOT,
            hidden = setOf("es-419"),
            groups = GroupsSummary(ChapterUploads.Mode.ONE_PER_CHAPTER, shown = 1, total = 3),
        ).activeCount shouldBe 5
    }

    @Test
    fun `downloaded-only mode's lock doesn't count`() {
        state(downloaded = TriState.ENABLED_IS, downloadedLocked = true).activeCount shouldBe 0
    }

    @Test
    fun `the filters are named by what they leave, the opposites by their own names`() {
        state(hidden = setOf("en")).filterNames shouldBe emptyList()
        state(unread = TriState.ENABLED_IS, bookmarked = TriState.ENABLED_IS, downloaded = TriState.ENABLED_IS)
            .filterNames shouldBe listOf(
            MR.strings.action_filter_unread,
            MR.strings.label_downloaded,
            MR.strings.action_filter_bookmarked,
        )
        state(unread = TriState.ENABLED_NOT, bookmarked = TriState.ENABLED_NOT, downloaded = TriState.ENABLED_NOT)
            .filterNames shouldBe listOf(
            MR.strings.label_read_chapters,
            MR.strings.neiro_not_downloaded,
            MR.strings.neiro_not_bookmarked,
        )
    }

    @Test
    fun `Locked is named, and offered for a title with locked chapters or while it is on`() {
        state(locked = TriState.ENABLED_IS).filterNames shouldBe listOf(MR.strings.preview_locked)
        state(locked = TriState.ENABLED_NOT).filterNames shouldBe listOf(MR.strings.neiro_not_locked)
        state().lockedOffered shouldBe false
        state(hasLocked = true).lockedOffered shouldBe true
        state(locked = TriState.ENABLED_NOT).lockedOffered shouldBe true
    }

    @Test
    fun `Clear turns the Show filters off and leaves the order`() = runBlocking<Unit> {
        val update = slot<MangaUpdate>()
        val repository = mockk<MangaRepository> { coEvery { update(capture(update)) } returns true }
        val order = Manga.CHAPTER_SORT_ASC or Manga.CHAPTER_SORTING_NUMBER
        val filters = Manga.CHAPTER_SHOW_UNREAD or Manga.CHAPTER_SHOW_NOT_DOWNLOADED or Manga.CHAPTER_SHOW_BOOKMARKED
        repository.clearFilters(Manga.create().copy(id = 1, chapterFlags = order or filters))
        update.captured.chapterFlags shouldBe order
    }

    @Test
    fun `One per chapter alone is no filter`() {
        state(groups = GroupsSummary(ChapterUploads.Mode.ONE_PER_CHAPTER, shown = 3, total = 3)).activeCount shouldBe 0
    }

    @Test
    fun `the groups shown are those the title has and doesn't hide`() {
        fun shown(available: Set<String>, excluded: Set<String>) =
            GroupsSummary.of(ChapterUploads.Mode.ALL_UPLOADS, available, excluded).let { it.shown to it.total }

        shown(setOf("a", "b", "c"), setOf("b")) shouldBe (2 to 3)
        shown(setOf("a"), setOf("gone")) shouldBe (1 to 1)
    }

    @Test
    fun `the full sheet shows every section in order when the title has several languages`() {
        state().sections(setOf(DISPLAY, SORT, GROUPS, LANGUAGES, SHOW)) shouldBe
            listOf(GROUPS, SHOW, LANGUAGES, SORT, DISPLAY)
    }

    @Test
    fun `Languages shows only while the filter applies`() {
        state(languages = listOf(en)).sections(ChapterSheetSection.all) shouldBe listOf(GROUPS, SHOW, SORT, DISPLAY)
        state(languages = emptyList()).sections(setOf(LANGUAGES)) shouldBe emptyList()
        // The last language left is hidden, so the chip stays to show it again
        state(languages = listOf(en), hidden = setOf("en")).sections(setOf(LANGUAGES)) shouldBe listOf(LANGUAGES)
    }

    @Test
    fun `a sheet of one section shows that one`() {
        state().sections(setOf(SORT)) shouldBe listOf(SORT)
    }

    @Test
    fun `a long press shows only that one, again shows all, on another switches to it`() {
        val all = listOf("a", "b", "c")
        val soloA = solo(all, emptySet(), "a")
        soloA shouldBe setOf("b", "c")
        solo(all, soloA, "a") shouldBe emptySet()
        solo(all, soloA, "b") shouldBe setOf("a", "c")
        // A hidden one is shown and soloed
        solo(all, setOf("a"), "a") shouldBe setOf("b", "c")
    }

    @Test
    fun `a long press keeps hidden keys the list doesn't have`() {
        val all = listOf("a", "b")
        solo(all, setOf("gone"), "a") shouldBe setOf("gone", "b")
        solo(all, setOf("gone", "b"), "a") shouldBe setOf("gone")
    }

    @Test
    fun `a long press on the only one shows it`() {
        solo(listOf("a"), emptySet(), "a") shouldBe emptySet()
        solo(listOf("a"), setOf("a"), "a") shouldBe emptySet()
    }

    @Test
    fun `a picked language shows alone, also when it already did`() {
        val all = listOf("a", "b", "c")
        only(all, emptySet(), "a") shouldBe setOf("b", "c")
        only(all, setOf("b", "c"), "a") shouldBe setOf("b", "c")
        only(all, setOf("a", "gone"), "a") shouldBe setOf("b", "c", "gone")
    }

    @Test
    fun `groups sort by ranking, then by the site's order, then by name`() {
        val siteOrder = mapOf("late" to 2, "early" to 0, "mid" to 1)
        sortGroupRows(setOf("late", "early", "mid", "Zed", "abe"), listOf("mid"), siteOrder) shouldBe
            listOf("mid", "early", "late", "abe", "Zed")
    }

    @Test
    fun `the usual group is the one most listed chapters are by`() {
        val shows = mapOf("a" to 3, "b" to 40)
        val one = ChapterUploads.Mode.ONE_PER_CHAPTER
        usualGroup(one, setOf("A", "B"), shows) shouldBe "B"
        usualGroup(one, setOf("B"), shows) shouldBe null
        usualGroup(ChapterUploads.Mode.ALL_UPLOADS, setOf("A", "B"), shows) shouldBe null
    }
}
