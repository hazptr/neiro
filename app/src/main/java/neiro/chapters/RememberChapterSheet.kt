package neiro.chapters

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import eu.kanade.domain.manga.model.downloadedFilter
import eu.kanade.tachiyomi.ui.manga.MangaViewModel
import neiro.library.SeriesKey
import neiro.preview.ChapterLanguageDisplay
import neiro.preview.ChapterLanguagePreferences
import neiro.story.ChapterWork
import neiro.thumbnails.ChapterThumbnailPreferences
import neiro.uploads.ChapterUploads
import neiro.uploads.ChapterUploadsPreferences
import tachiyomi.domain.manga.model.Manga
import tachiyomi.presentation.core.util.collectAsState

/**
 * The chapter sheet's state and actions for the series of [work]. The language, thumbnail and uploads settings are Neiro's and set
 * here; the rest go through [viewModel], Mihon's.
 */
@Composable
fun rememberChapterSheetModel(viewModel: MangaViewModel, work: ChapterWork): ChapterSheetModel {
    val series = work.state
    val manga = series.manga
    val availableScanlators = series.availableScanlators
    val excludedScanlators = series.excludedScanlators
    val downloadedOnly = series.downloadedOnly
    val settings = viewModel.chapterSettings
    val languagePreferences = settings.languages
    val uploadsPreferences = settings.uploads
    val key = SeriesKey.of(manga)

    val hiddenPreference = remember(key) { languagePreferences.hidden(manga) }
    val titleModePreference = remember(key) { uploadsPreferences.titleMode(manga) }
    val titleOrderPreference = remember(key) { uploadsPreferences.titleOrder(manga) }
    val hiddenLanguages by hiddenPreference.collectAsState()
    val titleMode by titleModePreference.collectAsState()
    val titleOrder by titleOrderPreference.collectAsState()
    val globalMode by uploadsPreferences.mode.collectAsState()
    val preferred by uploadsPreferences.preferredGroups.collectAsState()
    val mode = ChapterUploadsPreferences.effectiveMode(titleMode, globalMode)
    val blocked by uploadsPreferences.blockedGroups.collectAsState()

    val state = ChapterSheetState(
        unread = manga.unreadFilter,
        downloaded = manga.downloadedFilter(downloadedOnly),
        downloadedLocked = downloadedOnly,
        bookmarked = manga.bookmarkedFilter,
        languages = work.labels,
        hiddenLanguages = hiddenLanguages,
        groups = GroupsSummary.of(mode, availableScanlators, excludedScanlators),
        groupRows = work.groupRows,
        hiddenGroups = excludedScanlators,
        groupsOwnChoice = titleMode.isNotEmpty() || titleOrder.isNotEmpty(),
        sorting = manga.sorting,
        sortDescending = manga.sortDescending(),
        fromPlace = work.input.fromPlace,
        displayMode = manga.displayMode,
        languageDisplay = rememberLanguageDisplay(languagePreferences, manga),
        thumbnails = rememberThumbnailsShown(settings.thumbnails, manga),
        preferred = remember(preferred) { preferred.mapTo(HashSet(), ChapterUploads::normalized) },
        blocked = remember(blocked) { blocked.mapTo(HashSet(), ChapterUploads::normalized) },
        facts = work.facts,
        shows = work.shows,
        usualGroup = work.usualGroup,
        work = work,
        locked = series.listFilter.locked,
        hasLocked = work.hasLocked,
    )
    val actions = ChapterSheetActions(
        onUnread = viewModel::setUnreadFilter,
        onDownloaded = viewModel::setDownloadedFilter,
        onBookmarked = viewModel::setBookmarkedFilter,
        onLocked = { settings.locked.set(manga, it) },
        onLanguagesHidden = hiddenPreference::set,
        onOnePerChapter = { onePerChapter ->
            val newMode = if (onePerChapter) ChapterUploads.Mode.ONE_PER_CHAPTER else ChapterUploads.Mode.ALL_UPLOADS
            titleModePreference.set(newMode.name)
        },
        onGroupsHidden = viewModel::setExcludedScanlators,
        onGroupOrder = titleOrderPreference::set,
        onGroupsUseDefaults = {
            titleModePreference.delete()
            titleOrderPreference.delete()
        },
        onGroupsAsDefault = {
            uploadsPreferences.mode.set(mode)
            if (titleOrder.isNotEmpty()) {
                uploadsPreferences.preferredGroups.set(ChapterUploads.distinctGroups(titleOrder + preferred))
            }
            titleModePreference.delete()
            titleOrderPreference.delete()
        },
        onPrefer = { group, isPreferred ->
            val others = preferred.without(group)
            uploadsPreferences.preferredGroups.set(if (isPreferred) listOf(group) + others else others)
        },
        onBlock = { group, isBlocked ->
            val others = blocked.without(group).toSet()
            uploadsPreferences.blockedGroups.set(if (isBlocked) others + group else others)
            viewModel.setExcludedScanlators(
                if (isBlocked) excludedScanlators + group else excludedScanlators.without(group).toSet(),
            )
        },
        onSort = { sorting ->
            settings.order.set(manga, false)
            if (sorting != manga.sorting) viewModel.setSorting(sorting)
        },
        onDirection = { descending ->
            settings.order.set(manga, false)
            // Mihon's view model flips the direction of the mode it has
            if (descending != manga.sortDescending()) viewModel.setSorting(manga.sorting)
        },
        onFromPlace = { settings.order.set(manga, true) },
        onDisplayMode = viewModel::setDisplayMode,
        onLanguageDisplay = { languagePreferences.setDisplay(manga, it) },
        onThumbnails = { settings.thumbnails.setShown(manga, it) },
        onClearFilters = { settings.clearFilters(manga) },
        onReset = viewModel::resetToDefaultSettings,
        onSetAsDefault = viewModel::setCurrentSettingsAsDefault,
    )
    return state to actions
}

private fun Iterable<String>.without(group: String): List<String> =
    filterNot { ChapterUploads.normalized(it) == ChapterUploads.normalized(group) }

/** How [manga]'s chapter rows name their language, following its choice and the default. */
@Composable
private fun rememberLanguageDisplay(preferences: ChapterLanguagePreferences, manga: Manga): ChapterLanguageDisplay {
    val key = SeriesKey.of(manga)
    val flow = remember(key) { preferences.displayChanges(manga) }
    val initial = remember(key) { preferences.display(manga) }
    return flow.collectAsState(initial).value
}

/** Whether [manga]'s chapters show thumbnails, following its choice and the default. */
@Composable
private fun rememberThumbnailsShown(preferences: ChapterThumbnailPreferences, manga: Manga): Boolean {
    val key = SeriesKey.of(manga)
    val flow = remember(key) { preferences.shownChanges(manga) }
    val initial = remember(key) { preferences.isShown(manga) }
    return flow.collectAsState(initial).value
}
