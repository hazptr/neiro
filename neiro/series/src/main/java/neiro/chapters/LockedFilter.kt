package neiro.chapters

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.transformLatest
import neiro.live.isSold
import neiro.uploads.ChapterListFilter
import tachiyomi.core.common.preference.TriState
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ContentAccess
import tachiyomi.domain.manga.model.applyFilter
import kotlin.time.Clock
import kotlin.time.Instant

/** Mihon's kind of chapter filter for the locked ones: those [neiro.downloads.LockedChapters] keeps out of the queue. */
object LockedFilter {

    fun <T> apply(items: Sequence<T>, filter: TriState, chapterOf: (T) -> Chapter): Sequence<T> {
        if (filter == TriState.DISABLED) return items
        val now = Clock.System.now()
        return items.filter { item -> applyFilter(filter) { chapterOf(item).isSold(now) } }
    }

    /** [chapters] by [filter]: the one opened in the reader, [chapterId], stays. */
    fun apply(chapters: List<Chapter>, filter: TriState, chapterId: Long): List<Chapter> {
        val shown = apply(chapters.asSequence(), filter) { it }.mapTo(HashSet()) { it.id }
        return chapters.filter { it.id in shown || it.id == chapterId }
    }

    /**
     * [series], and while its filter is on the same again whenever one of its [chapters] opens, [with] the settings
     * that say so ([ChapterListFilter.Settings.openedAt]).
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun <T> asChaptersOpen(
        series: Flow<T>,
        settings: (T) -> ChapterListFilter.Settings,
        chapters: (T) -> List<Chapter>,
        with: (T, ChapterListFilter.Settings) -> T,
    ): Flow<T> = series.transformLatest { one ->
        val filter = settings(one)
        if (filter.locked == TriState.DISABLED) return@transformLatest emit(one)
        val times = chapters(one).mapNotNull { (it.contentAccess as? ContentAccess.Scheduled)?.unlockAt }.sorted()
        while (true) {
            val now = Clock.System.now()
            emit(with(one, filter.copy(openedAt = times.lastOrNull { it <= now })))
            val next: Instant = times.firstOrNull { it > now } ?: break
            delay(next - now)
        }
    }
}
