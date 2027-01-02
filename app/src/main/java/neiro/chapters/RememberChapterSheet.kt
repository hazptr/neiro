package neiro.chapters

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import eu.kanade.domain.manga.model.downloadedFilter
import eu.kanade.tachiyomi.ui.manga.MangaViewModel
import neiro.library.SeriesKey
import neiro.story.ChapterWork
import neiro.story.storyOf
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR

/**
 * The chapter sheet's state and actions for the series of [work]. Neiro's settings are [ChapterSettings]'; the rest go
 * through [viewModel], Mihon's.
 */
@Composable
fun rememberChapterSheetModel(viewModel: MangaViewModel, work: ChapterWork): ChapterSheetModel {
    val series = work.state
    val manga = series.manga
    val excludedScanlators = series.excludedScanlators
    val context = LocalContext.current
    val model = storyOf(manga.id)
    val settings = model.chapterSettings
    val key = SeriesKey.of(manga)
    val changes = remember(settings, key) { settings.changes(manga) }
    val chosen by changes.collectAsState(remember(changes) { settings.chosen(manga) })

    val state = ChapterSheetState(
        unread = manga.unreadFilter,
        downloaded = manga.downloadedFilter(series.downloadedOnly),
        downloadedLocked = series.downloadedOnly,
        bookmarked = manga.bookmarkedFilter,
        languages = work.labels,
        hiddenLanguages = chosen.hiddenLanguages,
        groups = GroupsSummary.of(chosen.mode, series.availableScanlators, excludedScanlators),
        groupRows = work.groupRows,
        hiddenGroups = excludedScanlators,
        groupsOwnChoice = chosen.hasOwnGroups,
        sorting = manga.sorting,
        sortDescending = manga.sortDescending(),
        fromPlace = work.input.fromPlace,
        displayMode = manga.displayMode,
        languageDisplay = chosen.languageDisplay,
        thumbnails = chosen.thumbnails,
        preferred = chosen.preferred,
        blocked = chosen.blocked,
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
        onLocked = { settings.setLocked(manga, it) },
        onLanguagesHidden = { settings.hideLanguages(manga, it) },
        onOnePerChapter = { settings.setOnePerChapter(manga, it) },
        onGroupsHidden = viewModel::setExcludedScanlators,
        onGroupOrder = { settings.setGroupOrder(manga, it) },
        onGroupsUseDefaults = { settings.useDefaultGroups(manga) },
        onGroupsAsDefault = { settings.setGroupsAsDefault(manga) },
        onPrefer = settings::prefer,
        onBlock = { group, isBlocked ->
            settings.block(group, isBlocked)
            viewModel.setExcludedScanlators(
                if (isBlocked) excludedScanlators + group else excludedScanlators.without(group).toSet(),
            )
        },
        onSort = { sorting ->
            settings.setFromPlace(manga, false)
            if (sorting != manga.sorting) viewModel.setSorting(sorting)
        },
        onDirection = { descending ->
            settings.setFromPlace(manga, false)
            // Mihon's view model flips the direction of the mode it has
            if (descending != manga.sortDescending()) viewModel.setSorting(manga.sorting)
        },
        onFromPlace = { settings.setFromPlace(manga, true) },
        onDisplayMode = viewModel::setDisplayMode,
        onLanguageDisplay = { settings.setLanguageDisplay(manga, it) },
        onThumbnails = { settings.showThumbnails(manga, it) },
        onClearFilters = { settings.clearFilters(manga) },
        onReset = { settings.reset(manga) },
        onSetAsDefault = { applyToExisting ->
            // What was just set may not stand in the rows yet
            model.setAsDefault(viewModel.manga ?: manga, applyToExisting) {
                viewModel.snackbarHostState.showSnackbar(context.stringResource(MR.strings.chapter_settings_updated))
            }
        },
    )
    return state to actions
}
