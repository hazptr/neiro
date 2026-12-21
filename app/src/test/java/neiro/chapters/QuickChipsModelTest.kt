package neiro.chapters

import io.kotest.matchers.shouldBe
import neiro.chapters.QuickChip.BOOKMARKED
import neiro.chapters.QuickChip.DOWNLOADED
import neiro.chapters.QuickChip.GROUPS
import neiro.chapters.QuickChip.LANGUAGE
import neiro.chapters.QuickChip.SORT
import neiro.chapters.QuickChip.UNREAD
import neiro.preview.ChapterLanguage
import neiro.preview.ChapterLanguageDisplay
import neiro.uploads.ChapterUploads
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.TriState
import tachiyomi.domain.manga.model.Manga
import tachiyomi.i18n.MR

class QuickChipsModelTest {

    private val en = ChapterLanguage("en", "en")
    private val ja = ChapterLanguage("ja", "ja")
    private val es = ChapterLanguage("es-419", "es_419")

    private fun state(
        languages: List<Pair<ChapterLanguage, String>> = listOf(en to "English", ja to "Japanese"),
        hidden: Set<String> = emptySet(),
        groups: GroupsSummary = GroupsSummary(ChapterUploads.Mode.ALL_UPLOADS, shown = 2, total = 2),
    ) = ChapterSheetState(
        unread = TriState.DISABLED,
        downloaded = TriState.DISABLED,
        downloadedLocked = false,
        bookmarked = TriState.DISABLED,
        languages = languages,
        hiddenLanguages = hidden,
        groups = groups,
        groupRows = null,
        hiddenGroups = emptySet(),
        groupsOwnChoice = false,
        sorting = Manga.CHAPTER_SORTING_NUMBER,
        sortDescending = true,
        displayMode = Manga.CHAPTER_DISPLAY_NAME,
        languageDisplay = ChapterLanguageDisplay.NAME,
        thumbnails = false,
    )

    @Test
    fun `by default Groups, Sort, Unread and Language show, Downloaded and Bookmarked are off`() {
        val choice = QuickChipChoice.decode("")
        choice shouldBe QuickChipChoice.DEFAULT
        choice.shown shouldBe listOf(GROUPS, SORT, UNREAD, LANGUAGE)
        choice.order shouldBe listOf(GROUPS, SORT, UNREAD, LANGUAGE, DOWNLOADED, BOOKMARKED)
    }

    @Test
    fun `a choice survives encoding`() {
        val choice =
            QuickChipChoice(listOf(BOOKMARKED, SORT, GROUPS, UNREAD, LANGUAGE, DOWNLOADED), setOf(BOOKMARKED, UNREAD))
        choice.encode() shouldBe "bookmarked,-sort,-groups,unread,-language,-downloaded"
        QuickChipChoice.decode(choice.encode()) shouldBe choice
    }

    @Test
    fun `all off stays all off`() {
        val off = QuickChipChoice.DEFAULT.copy(enabled = emptySet())
        QuickChipChoice.decode(off.encode()) shouldBe off
        off.shown shouldBe emptyList()
    }

    @Test
    fun `unknown and repeated ids drop, chips the value lacks follow, off`() {
        QuickChipChoice.decode("sort,tune,-unread,sort,groups") shouldBe QuickChipChoice(
            order = listOf(SORT, UNREAD, GROUPS, LANGUAGE, DOWNLOADED, BOOKMARKED),
            enabled = setOf(SORT, GROUPS),
        )
    }

    @Test
    fun `switching and reordering`() {
        val choice = QuickChipChoice.DEFAULT.withEnabled(BOOKMARKED, true).withEnabled(GROUPS, false)
        choice.shown shouldBe listOf(SORT, UNREAD, LANGUAGE, BOOKMARKED)
        choice.withOrder(listOf(BOOKMARKED, SORT, UNREAD, LANGUAGE, DOWNLOADED, GROUPS)).shown shouldBe
            listOf(BOOKMARKED, SORT, UNREAD, LANGUAGE)
    }

    @Test
    fun `Groups and Language show only on series with several`() {
        val all = QuickChipChoice(QuickChip.entries, QuickChip.entries.toSet())
        all.chipsFor(state()) shouldBe QuickChip.entries
        val single = state(
            languages = listOf(en to "English"),
            groups = GroupsSummary(ChapterUploads.Mode.ALL_UPLOADS, shown = 1, total = 1),
        )
        all.chipsFor(single) shouldBe listOf(SORT, UNREAD, DOWNLOADED, BOOKMARKED)
        // The only language is hidden: the chip stays so it can be shown again
        all.chipsFor(single.copy(hiddenLanguages = setOf("en"))) shouldBe
            listOf(SORT, UNREAD, LANGUAGE, DOWNLOADED, BOOKMARKED)
    }

    @Test
    fun `the series shows its chips in the user's order`() {
        QuickChipChoice(listOf(LANGUAGE, UNREAD, SORT, GROUPS, DOWNLOADED, BOOKMARKED), setOf(LANGUAGE, SORT, GROUPS))
            .chipsFor(state()) shouldBe listOf(LANGUAGE, SORT, GROUPS)
    }

    @Test
    fun `the Groups chip says Groups, the one shown group, or how many show`() {
        val mode = ChapterUploads.Mode.ALL_UPLOADS
        GroupsChipLabel.of(GroupsSummary.of(mode, setOf("a", "b", "c"), emptySet())) shouldBe GroupsChipLabel.All
        GroupsChipLabel.of(GroupsSummary.of(mode, setOf("a", "b", "c"), setOf("a", "c"))) shouldBe
            GroupsChipLabel.Only("b")
        GroupsChipLabel.of(GroupsSummary.of(mode, setOf("a", "b", "c"), setOf("a"))) shouldBe
            GroupsChipLabel.Some(shown = 2, total = 3)
        GroupsChipLabel.of(GroupsSummary.of(mode, setOf("a", "b"), setOf("a", "b"))) shouldBe
            GroupsChipLabel.Some(shown = 0, total = 2)
        GroupsChipLabel.of(GroupsSummary.of(mode, setOf("a"), emptySet())) shouldBe GroupsChipLabel.All
    }

    @Test
    fun `the Language chip names the shown languages while some are hidden`() {
        val three = listOf(en to "English", ja to "Japanese", es to "Spanish")
        state(languages = three).shownLanguageLabels() shouldBe emptyList()
        state(languages = three, hidden = setOf("es-419")).shownLanguageLabels() shouldBe listOf("English", "Japanese")
        state(languages = three, hidden = setOf("en", "ja", "es-419")).shownLanguageLabels() shouldBe emptyList()
        // A hidden language the title doesn't have filters nothing
        state(languages = three, hidden = setOf("fr")).shownLanguageLabels() shouldBe emptyList()
    }

    @Test
    fun `the Sort chip names the mode and its direction`() {
        sortModeLabel(Manga.CHAPTER_SORTING_NUMBER) shouldBe MR.strings.neiro_chapters_number
        sortModeLabel(Manga.CHAPTER_SORTING_UPLOAD_DATE) shouldBe MR.strings.neiro_chapters_date
        sortModeLabel(Manga.CHAPTER_SORTING_ALPHABET) shouldBe MR.strings.neiro_chapters_name
        sortModeLabel(Manga.CHAPTER_SORTING_SOURCE) shouldBe MR.strings.neiro_chapters_source
        sortDirectionLabel(descending = true) shouldBe MR.strings.neiro_filters_sort_descending
        sortDirectionLabel(descending = false) shouldBe MR.strings.neiro_filters_sort_ascending
    }

    @Test
    fun `the show-only tour step points at Groups, else Language`() {
        soloTourChip(listOf(SORT, LANGUAGE, GROUPS)) shouldBe GROUPS
        soloTourChip(listOf(SORT, LANGUAGE)) shouldBe LANGUAGE
        soloTourChip(listOf(SORT, UNREAD)) shouldBe null
    }

    @Test
    fun `the chips that open a section open their own`() {
        GROUPS.section shouldBe ChapterSheetSection.GROUPS
        SORT.section shouldBe ChapterSheetSection.SORT
        LANGUAGE.section shouldBe ChapterSheetSection.LANGUAGES
        UNREAD.section shouldBe null
    }
}
