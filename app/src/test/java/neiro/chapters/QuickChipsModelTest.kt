package neiro.chapters

import io.kotest.matchers.shouldBe
import neiro.chapters.QuickChip.BOOKMARKED
import neiro.chapters.QuickChip.DOWNLOADED
import neiro.chapters.QuickChip.LANGUAGE
import neiro.chapters.QuickChip.UNREAD
import neiro.preview.ChapterLanguage
import neiro.preview.ChapterLanguageDisplay
import neiro.uploads.ChapterUploads
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.TriState
import tachiyomi.domain.manga.model.Manga

class QuickChipsModelTest {

    private val en = ChapterLanguage("en", "en")
    private val ja = ChapterLanguage("ja", "ja")
    private val es = ChapterLanguage("es-419", "es_419")

    private fun state(
        languages: List<Pair<ChapterLanguage, String>> = listOf(en to "English", ja to "Japanese"),
        hidden: Set<String> = emptySet(),
    ) = ChapterSheetState(
        unread = TriState.DISABLED,
        downloaded = TriState.DISABLED,
        downloadedLocked = false,
        bookmarked = TriState.DISABLED,
        languages = languages,
        hiddenLanguages = hidden,
        groups = GroupsSummary(ChapterUploads.Mode.ALL_UPLOADS, shown = 2, total = 2),
        groupRows = null,
        hiddenGroups = emptySet(),
        groupsOwnChoice = false,
        sorting = Manga.CHAPTER_SORTING_NUMBER,
        sortDescending = true,
        fromPlace = false,
        displayMode = Manga.CHAPTER_DISPLAY_NAME,
        languageDisplay = ChapterLanguageDisplay.NAME,
        thumbnails = false,
    )

    @Test
    fun `by default only Language shows`() {
        val choice = QuickChipChoice.decode("")
        choice shouldBe QuickChipChoice.DEFAULT
        choice.shown shouldBe listOf(LANGUAGE)
        choice.order shouldBe listOf(UNREAD, LANGUAGE, DOWNLOADED, BOOKMARKED)
    }

    @Test
    fun `a choice survives encoding`() {
        val choice = QuickChipChoice(listOf(BOOKMARKED, UNREAD, LANGUAGE, DOWNLOADED), setOf(BOOKMARKED, UNREAD))
        choice.encode() shouldBe "bookmarked,unread,-language,-downloaded"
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
        QuickChipChoice.decode("bookmarked,sort,-unread,bookmarked,groups") shouldBe QuickChipChoice(
            order = listOf(BOOKMARKED, UNREAD, LANGUAGE, DOWNLOADED),
            enabled = setOf(BOOKMARKED),
        )
    }

    @Test
    fun `switching and reordering`() {
        val choice = QuickChipChoice(QuickChip.entries, setOf(UNREAD, LANGUAGE))
            .withEnabled(BOOKMARKED, true).withEnabled(UNREAD, false)
        choice.shown shouldBe listOf(LANGUAGE, BOOKMARKED)
        choice.withOrder(listOf(BOOKMARKED, UNREAD, LANGUAGE, DOWNLOADED)).shown shouldBe listOf(BOOKMARKED, LANGUAGE)
    }

    @Test
    fun `Language shows only on series with several`() {
        val all = QuickChipChoice(QuickChip.entries, QuickChip.entries.toSet())
        all.chipsFor(state()) shouldBe QuickChip.entries
        val single = state(languages = listOf(en to "English"))
        all.chipsFor(single) shouldBe listOf(UNREAD, DOWNLOADED, BOOKMARKED)
        // The only language is hidden: the chip stays so it can be shown again
        all.chipsFor(single.copy(hiddenLanguages = setOf("en"))) shouldBe
            listOf(UNREAD, LANGUAGE, DOWNLOADED, BOOKMARKED)
    }

    @Test
    fun `the series shows its chips in the user's order`() {
        QuickChipChoice(listOf(LANGUAGE, BOOKMARKED, UNREAD, DOWNLOADED), setOf(LANGUAGE, UNREAD))
            .chipsFor(state()) shouldBe listOf(LANGUAGE, UNREAD)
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
}
