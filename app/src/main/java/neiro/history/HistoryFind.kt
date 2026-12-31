package neiro.history

import android.app.Application
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Stable
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import eu.kanade.presentation.history.HistoryUiModel
import eu.kanade.tachiyomi.data.download.DownloadCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combineTransform
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import mihon.core.metro.metroGraph
import neiro.uploads.ChapterListCounts
import neiro.uploads.SeriesLists
import tachiyomi.core.common.util.lang.pausedWhileUnsubscribed
import tachiyomi.data.Database
import tachiyomi.data.subscribeToList
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.source.local.LocalSource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/**
 * History's search: every series of [history], filtered and by title. What it is [asked] lives as long as it is open,
 * null while it isn't. [scope] is History's, which pauses with its screen.
 */
@Stable
class HistoryFind(history: Flow<List<HistoryUiModel>>, scope: CoroutineScope) {

    private val graph = Injekt.get<Application>().metroGraph<HistoryFindGraph>()

    private val _asked = MutableStateFlow<Asked?>(null)
    val asked: StateFlow<Asked?> = _asked.asStateFlow()

    /** Where its covers stand, which a series opened from it doesn't change. */
    var grid = LazyGridState()
        private set
    private var placedFor = Asked()

    /** The series with chapters left, null while nobody asks. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val unread: Flow<Set<Long>?> = _asked
        .map { it != null && FindWord.UNREAD in it.words }
        .distinctUntilChanged()
        .flatMapLatest { if (it) unreadSeries(graph.database, SeriesLists.counts) else flowOf(null) }

    /** Null until it is known, and while Find isn't open. */
    val found: StateFlow<Found?> = combineTransform(
        history,
        _asked,
        unread,
        graph.downloadCache.changes.pausedWhileUnsubscribed(),
    ) { rows, asked, unread, _ ->
        when {
            asked == null -> emit(null)

            FindWord.UNREAD in asked.words && unread == null -> Unit

            else -> {
                val read = rows.filterIsInstance<HistoryUiModel.Item>()
                val downloaded = if (FindWord.DOWNLOADED in asked.words) downloaded(read) else emptySet()
                emit(asked.find(read, unread.orEmpty(), downloaded))
            }
        }
    }
        .flowOn(Dispatchers.Default)
        .stateIn(scope, SharingStarted.Eagerly, null)

    /** Opens it, or changes its text; null leaves it. */
    fun search(query: String?) {
        if (_asked.value == null) {
            grid = LazyGridState()
            placedFor = Asked()
        }
        _asked.update { asked -> query?.let { (asked ?: Asked()).copy(query = it) } }
    }

    fun tap(word: FindWord) = _asked.update { it?.tap(word) }

    /** Turns its words off. */
    fun showAll() = _asked.update { it?.copy(words = emptyMap()) }

    /** Puts the covers at their top when they are [found] for something else than the last ones. */
    fun place(found: Found) {
        if (found.asked == placedFor) return
        placedFor = found.asked
        grid.requestScrollToItem(0)
    }

    /** By the library's rule: from a source on the device, or with any chapter stored. */
    private fun downloaded(read: List<HistoryUiModel.Item>): Set<Long> {
        val series = read.map {
            Manga.create().copy(id = it.item.mangaId, source = it.item.coverData.sourceId, title = it.item.sourceTitle)
        }
        val counts = graph.downloadCache.getDownloadCounts(series)
        return series.filter { it.source == LocalSource.ID || counts.getValue(it.id) > 0 }.mapTo(HashSet()) { it.id }
    }
}

/** The series read that the library's Unread would show, were they all in it. */
internal fun unreadSeries(database: Database, counts: ChapterListCounts): Flow<Set<Long>> =
    counts.library(countRead(database))
        .map { series -> series.filter { it.unreadCount > 0 }.mapTo(HashSet()) { it.id } }

/** Every series read, with only what [ChapterListCounts] needs of it. */
internal fun countRead(database: Database): Flow<List<LibraryManga>> = database.neiroHistoryQueries
    .countRead { id, source, url, title, total, read, bookmarks, latestUpload, fetchedAt ->
        LibraryManga(
            manga = Manga.create().copy(id = id, source = source, url = url, title = title),
            categories = emptyList(),
            totalChapters = total,
            readCount = read.toLong(),
            bookmarkCount = bookmarks.toLong(),
            latestUpload = latestUpload,
            chapterFetchedAt = fetchedAt,
            lastRead = null,
        )
    }
    .subscribeToList()

@ContributesTo(AppScope::class)
interface HistoryFindGraph {
    val database: Database
    val downloadCache: DownloadCache
}
