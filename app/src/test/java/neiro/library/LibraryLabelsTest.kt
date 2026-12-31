package neiro.library

import eu.kanade.tachiyomi.ui.library.LibraryItem
import io.kotest.matchers.shouldBe
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.atStartOfDayIn
import org.junit.jupiter.api.Test
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.domain.library.model.LibrarySort
import tachiyomi.domain.manga.model.Manga
import java.util.Locale
import kotlin.time.Instant

class LibraryLabelsTest {

    private val monday = LocalDate(2026, 12, 21)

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
