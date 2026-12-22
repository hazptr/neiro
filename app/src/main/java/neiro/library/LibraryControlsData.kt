package neiro.library

import dev.icerock.moko.resources.StringResource
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.track.TrackerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import neiro.downloads.NotOnSource
import neiro.home.HomePreferences
import neiro.updates.UpdateFilter
import neiro.uploads.ChapterListCounts
import neiro.uploads.ChapterListFilter
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.TriState
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.service.getChapterSort
import tachiyomi.domain.history.interactor.GetHistory
import tachiyomi.domain.history.model.HistoryWithRelations
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.MangaCover
import tachiyomi.i18n.MR

/** The chapter to continue with: the next one to read in the library series read last. */
data class ContinueReading(
    val mangaId: Long,
    val chapterId: Long,
    val title: String,
    val cover: MangaCover,
    val chapterNumber: Double,
    val chapterName: String,
)

/**
 * The Continue reading pill's chapter: the next unread one the series page lists, from the last chapter read on
 * ([ContinueChapter]), for the library series read most recently that has one. History's list changes with every read and with chapters' read
 * state, so this follows; kept for the process, so the pill is there at once each time the library shows.
 */
@Inject
@SingleIn(AppScope::class)
class LibraryContinue(
    private val getHistory: GetHistory,
    private val getChapters: GetChaptersByMangaId,
    private val getManga: GetManga,
    private val homePreferences: HomePreferences,
) {
    /** Null while the Continue reading button is off, without reading History. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val next: StateFlow<ContinueReading?> = homePreferences.libraryContinue.changes()
        .flatMapLatest { on -> if (on) chapter() else flowOf(null) }
        .stateIn(CoroutineScope(SupervisorJob()), SharingStarted.WhileSubscribed(5_000), null)

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun chapter(): Flow<ContinueReading?> = HiddenSeries.history(getHistory.subscribe(""))
        .map { list -> list.filter { it.coverData.isMangaFavorite }.take(MAX_SERIES) }
        .conflate()
        .mapLatest { recent ->
            recent.firstNotNullOfOrNull { last ->
                val chapter = nextChapter(last) ?: return@firstNotNullOfOrNull null
                ContinueReading(
                    mangaId = last.mangaId,
                    chapterId = chapter.id,
                    title = last.title,
                    cover = last.coverData,
                    chapterNumber = chapter.chapterNumber,
                    chapterName = chapter.name,
                )
            }
        }
        .flowOn(Dispatchers.IO)

    private suspend fun nextChapter(last: HistoryWithRelations): Chapter? {
        val manga = getManga.await(last.mangaId) ?: return null
        val listed = getChapters.await(manga.id, applyScanlatorFilter = true)
        val counted = ChapterListCounts.counted(listed, emptySet(), NotOnSource.kept(manga))
        val shown = ChapterListFilter.apply(counted, manga, keepId = last.chapterId) { it }
            .sortedWith(getChapterSort(manga, sortDescending = false))
        return ContinueChapter.of(shown, getChapters.await(manga.id), last.chapterId, last.chapterNumber)
    }

    private companion object {
        /** The recent library series looked at for a next chapter, newest first. */
        const val MAX_SERIES = 20
    }
}

/** A library filter that's on: its name, and whether it excludes ("Not unread") instead of including. */
data class ActiveFilter(val label: FilterLabel, val excluded: Boolean)

/** A filter's name: one of the library's strings, or a tracker's name. */
sealed interface FilterLabel {
    data class Res(val res: StringResource) : FilterLabel
    data class Name(val name: String) : FilterLabel
}

/** The library's filters that are on, the ones Mihon counts as active filters, and clearing them all. */
@Inject
@SingleIn(AppScope::class)
class LibraryFilters(
    private val preferences: LibraryPreferences,
    private val trackerManager: TrackerManager,
    private val updateFilter: UpdateFilter,
) {
    private fun fixed(): List<Pair<FilterLabel, Preference<TriState>>> = listOf(
        FilterLabel.Res(MR.strings.label_downloaded) to preferences.filterDownloaded,
        FilterLabel.Res(MR.strings.action_filter_unread) to preferences.filterUnread,
        FilterLabel.Res(MR.strings.label_started) to preferences.filterStarted,
        FilterLabel.Res(MR.strings.action_filter_bookmarked) to preferences.filterBookmarked,
        FilterLabel.Res(MR.strings.completed) to preferences.filterCompleted,
        FilterLabel.Res(MR.strings.neiro_updates_filter_failed) to updateFilter.failed,
        FilterLabel.Res(MR.strings.neiro_updates_filter_skipped) to updateFilter.skipped,
        FilterLabel.Res(MR.strings.action_filter_interval_custom) to preferences.filterIntervalCustom,
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun all(): Flow<List<Pair<FilterLabel, Preference<TriState>>>> =
        trackerManager.loggedInTrackersFlow().map { trackers ->
            fixed() + trackers.map { FilterLabel.Name(it.name) to preferences.filterTracking(it.id.toInt()) }
        }

    /** The filters that are on, in the filter sheet's order. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun active(): Flow<List<ActiveFilter>> = all().flatMapLatest { filters ->
        if (filters.isEmpty()) return@flatMapLatest flowOf(emptyList())
        combine(filters.map { (label, pref) -> pref.changes().map { label to it } }) { activeFilters(it.toList()) }
    }

    /** Turns every filter off, the trackers' too. */
    fun clear() {
        fixed().forEach { it.second.set(TriState.DISABLED) }
        trackerManager.trackers.forEach { preferences.filterTracking(it.id.toInt()).set(TriState.DISABLED) }
    }
}

/** The filters on among [states] (each filter's name and state), in order. */
fun activeFilters(states: List<Pair<FilterLabel, TriState>>): List<ActiveFilter> = states.mapNotNull { (label, state) ->
    when (state) {
        TriState.DISABLED -> null
        TriState.ENABLED_IS -> ActiveFilter(label, excluded = false)
        TriState.ENABLED_NOT -> ActiveFilter(label, excluded = true)
    }
}

@ContributesTo(AppScope::class)
interface LibraryControlsGraph {
    val libraryContinue: LibraryContinue
    val libraryFilters: LibraryFilters
}
