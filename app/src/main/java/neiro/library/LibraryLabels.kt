package neiro.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import eu.kanade.tachiyomi.ui.library.LibraryItem
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.toLocalDateTime
import neiro.look.appLocale
import neiro.look.grouped
import neiro.preview.percent
import neiro.preview.shownRating
import neiro.scroll.Letters
import neiro.scroll.ScrollLabels
import neiro.scroll.rememberDayText
import neiro.tray.Tray
import tachiyomi.domain.library.model.LibrarySort
import java.util.Locale
import kotlin.time.Instant

/** What a view's list, [items] by [sort], says on its scroller. [trays] are open among them; [covered] is over it. */
@Composable
internal fun libraryLabels(
    items: List<LibraryItem>,
    sort: LibrarySort.Type,
    trays: List<Pair<Tray<*>, Int>>,
    covered: () -> Int,
): ScrollLabels {
    val day = rememberDayText()
    val locale = appLocale()
    val top by rememberUpdatedState(covered)
    val open by rememberUpdatedState(trays)
    return remember(items, sort, day, locale) {
        val rows by lazy(LazyThreadSafetyMode.NONE) { items.associateBy { it.id } }
        val words = SortWords(sort, locale, day)
        ScrollLabels(covered = { top() }) { key ->
            val item = rows[key] ?: open.find { it.first.key == key }?.let { items.getOrNull(it.second) }
            item?.let(words::of)
        }
    }
}

/** Where a series is in a list by [sort], in a word; null for sorts that have none. */
internal class SortWords(
    private val sort: LibrarySort.Type,
    private val locale: Locale,
    private val day: (LocalDate) -> String,
) {
    private val letters = Letters(locale)

    fun of(item: LibraryItem): String? {
        val series = item.libraryManga
        return when (sort) {
            LibrarySort.Type.Alphabetical -> letters.first(series.manga.title)

            LibrarySort.Type.UnreadCount -> grouped(series.unreadCount.toInt())

            LibrarySort.Type.TotalChapters -> grouped(series.totalChapters.toInt())

            LibrarySort.Type.LastRead -> dayOf(series.lastRead)

            LibrarySort.Type.LastUpdate -> dayOf(series.manga.lastUpdate)

            LibrarySort.Type.LatestChapter -> dayOf(series.latestUpload)

            LibrarySort.Type.ChapterFetchDate -> dayOf(series.chapterFetchedAt)

            LibrarySort.Type.DateAdded -> dayOf(series.manga.favoriteAt)

            LibrarySort.Type.Score -> series.manga.shownRating?.let { percent(it.score, locale) }

            // The trackers' scores aren't known here, and random has no order
            LibrarySort.Type.TrackerMean, LibrarySort.Type.Random -> null
        }
    }

    private fun dayOf(time: Instant?): String? = time?.takeIf { it.toEpochMilliseconds() > 0 }
        ?.toLocalDateTime(TimeZoneContext.System.currentTimeZone())?.date?.let(day)
}
