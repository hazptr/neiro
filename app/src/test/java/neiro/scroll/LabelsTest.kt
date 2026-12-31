package neiro.scroll

import eu.kanade.presentation.history.HistoryUiModel
import eu.kanade.tachiyomi.ui.library.LibraryItem
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.atStartOfDayIn
import neiro.history.historyDays
import neiro.library.SortWords
import org.junit.jupiter.api.Test
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.domain.library.model.LibrarySort
import tachiyomi.domain.manga.model.Manga
import java.util.Locale
import kotlin.time.Instant

class LabelsTest {

    private val monday = LocalDate(2026, 12, 21)

    @Test
    fun `names go by their first letter`() {
        val letters = Letters(Locale.ENGLISH)
        fun first(name: String) = letters.first(name)
        first("amber") shouldBe "A"
        first(" Éclair") shouldBe "E"
        first("100 days") shouldBe "#"
        first("“Quoted”") shouldBe "#"
        first("가나") shouldBe "가"
        first("Йод") shouldBe "Й"
        first("  ") shouldBe null
        // An emoji is one character of two halves
        first("🌙 Moon") shouldBe "#"
        Letters(Locale.forLanguageTag("sv")).first("Ånga") shouldBe "Å"
    }

    @Test
    fun `sections stand by the letters where there are several`() {
        fun section(name: String) = ListSection("h-$name", name, listOf("$name-1" to "amber", "$name-2" to "Birch"))
        sectionLabels(listOf(section("English")), Locale.ENGLISH) shouldBe
            mapOf("h-English" to "English", "English-1" to "A", "English-2" to "B")
        val two = sectionLabels(listOf(section("English"), section("French")), Locale.ENGLISH)
        two["h-French"] shouldBe "French"
        two["French-2"] shouldBe "B · French"
    }

    @Test
    fun `History's rows have the day over them`() {
        val sunday = LocalDate(2026, 12, 20)
        fun read(id: Long) = HistoryUiModel.Item(mockk { every { this@mockk.id } returns id })
        val rows = listOf(HistoryUiModel.Header(monday), read(1), read(2), HistoryUiModel.Header(sunday), read(3))
        historyDays(rows).values.toList() shouldBe listOf(monday, monday, monday, sunday, sunday)
        historyDays(rows)["history-3"] shouldBe sunday
        historyDays(emptyList()) shouldBe emptyMap()
    }

    private fun item(manga: Manga = Manga.create(), total: Long = 0, read: Long = 0, lastRead: Instant? = null) =
        LibraryItem(
            libraryManga = LibraryManga(manga, emptyList(), total, read, 0, null, null, lastRead),
            downloadCount = 0,
            unreadCount = total - read,
            isLocal = false,
            sourceName = "",
            sourceLanguage = "",
            badges = LibraryItem.Badges(0, 0, false, ""),
        )

    private fun word(sort: LibrarySort.Type, item: LibraryItem) = SortWords(
        sort,
        Locale.ENGLISH,
        LocalDate::toString,
    ).of(item)

    @Test
    fun `the library says what it is sorted by`() {
        word(LibrarySort.Type.Alphabetical, item(Manga.create().copy(title = "birch"))) shouldBe "B"
        word(LibrarySort.Type.UnreadCount, item(total = 30, read = 18)) shouldBe "12"
        word(LibrarySort.Type.TotalChapters, item(total = 30, read = 18)) shouldBe "30"
        val time = monday.atStartOfDayIn(TimeZoneContext.System.currentTimeZone())
        word(LibrarySort.Type.LastRead, item(lastRead = time)) shouldBe "2026-12-21"
        word(LibrarySort.Type.DateAdded, item(Manga.create().copy(favoriteAt = time))) shouldBe "2026-12-21"
    }

    @Test
    fun `without a word there is none`() {
        word(LibrarySort.Type.LastRead, item()) shouldBe null
        word(LibrarySort.Type.LastRead, item(lastRead = Instant.fromEpochMilliseconds(0))) shouldBe null
        word(LibrarySort.Type.Score, item()) shouldBe null
        word(LibrarySort.Type.TrackerMean, item(total = 3)) shouldBe null
        word(LibrarySort.Type.Random, item(total = 3)) shouldBe null
    }
}
