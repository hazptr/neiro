package neiro.chapters

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import eu.kanade.domain.manga.model.downloadedFilter
import eu.kanade.tachiyomi.ui.manga.MangaViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import mihon.core.metro.metroGraph
import neiro.preview.ChapterLanguageFilter
import neiro.preview.ChapterLanguageGraph
import neiro.preview.appLocale
import neiro.preview.languageName
import neiro.preview.rememberChapterLanguageDisplay
import neiro.series.SeriesKey
import neiro.thumbnails.rememberChapterThumbnailsShown
import neiro.thumbnails.setChapterThumbnailsShown
import neiro.uploads.ChapterUploads
import neiro.uploads.ChapterUploadsGraph

/** The series page's chapter settings: [ChapterSheet] of [sections] over [series], set through [viewModel]. */
@Composable
fun ChapterSettingsSheet(
    viewModel: MangaViewModel,
    series: MangaViewModel.State.Success,
    onDismissRequest: () -> Unit,
    sections: Set<ChapterSheetSection> = ChapterSheetSection.all,
) {
    val (state, actions) = rememberChapterSheetModel(viewModel, series)
    ChapterSheet(state = state, actions = actions, onDismissRequest = onDismissRequest, sections = sections)
}

/**
 * The chapter sheet's state and actions for [series]. The language, thumbnail and uploads settings are Neiro's and set
 * here; the rest go through [viewModel], Mihon's.
 */
@Composable
internal fun rememberChapterSheetModel(
    viewModel: MangaViewModel,
    series: MangaViewModel.State.Success,
): Pair<ChapterSheetState, ChapterSheetActions> {
    val manga = series.manga
    val availableScanlators = series.availableScanlators
    val excludedScanlators = series.excludedScanlators
    val downloadedOnly = series.downloadedOnly
    val context = LocalContext.current
    val uploadsGraph = remember { context.metroGraph<ChapterUploadsGraph>() }
    val languagePreferences = remember { context.metroGraph<ChapterLanguageGraph>().chapterLanguagePreferences }
    val uploadsPreferences = uploadsGraph.chapterUploadsPreferences
    val key = SeriesKey.of(manga)

    val hiddenPreference = remember(key) { languagePreferences.hidden(manga) }
    val hidden by remember(key) { hiddenPreference.changes() }.collectAsState(hiddenPreference.get())
    val locale = appLocale()
    val languages = remember(series.chapters, locale) {
        ChapterLanguageFilter.labels(ChapterLanguageFilter.languages(series.chapters.map { it.chapter })) {
            languageName(it, locale)
        }
    }

    val titleModePreference = remember(key) { uploadsPreferences.titleMode(manga) }
    val titleOrderPreference = remember(key) { uploadsPreferences.titleOrder(manga) }
    val titleMode by remember(key) { titleModePreference.changes() }.collectAsState(titleModePreference.get())
    val titleOrder by remember(key) { titleOrderPreference.changes() }.collectAsState(titleOrderPreference.get())
    val globalMode by remember { uploadsPreferences.mode.changes() }.collectAsState(uploadsPreferences.mode.get())
    val preferred by remember { uploadsPreferences.preferredGroups.changes() }
        .collectAsState(uploadsPreferences.preferredGroups.get())
    val mode = ChapterUploads.Mode.entries.firstOrNull { it.name == titleMode } ?: globalMode
    // First appearance in the site's order, to break ties between unranked groups. The rows wait for it, so the list
    // doesn't reorder under the user
    val siteOrder by produceState<Map<String, Int>?>(null, manga.id, availableScanlators) {
        value = withContext(Dispatchers.IO) {
            uploadsGraph.chapterRepository.getChapterByMangaId(manga.id)
                .sortedBy { it.sourceOrder }
                .flatMap(ChapterUploads::filterGroupsOf)
                .distinct()
                .withIndex()
                .associate { it.value to it.index }
        }
    }
    val ranking = titleOrder.ifEmpty { preferred }
    val groupRows = remember(availableScanlators, excludedScanlators, ranking, siteOrder) {
        // An exclusion no chapter names, like a joint credit stored whole by older versions, still hides chapters
        siteOrder?.let { sortGroupRows(availableScanlators + excludedScanlators, ranking, it) }
    }

    val state = ChapterSheetState(
        unread = manga.unreadFilter,
        downloaded = manga.downloadedFilter(downloadedOnly),
        downloadedLocked = downloadedOnly,
        bookmarked = manga.bookmarkedFilter,
        languages = languages,
        hiddenLanguages = hidden,
        groups = GroupsSummary.of(mode, availableScanlators, excludedScanlators),
        groupRows = groupRows,
        hiddenGroups = excludedScanlators,
        groupsOwnChoice = titleMode.isNotEmpty() || titleOrder.isNotEmpty(),
        sorting = manga.sorting,
        sortDescending = manga.sortDescending(),
        displayMode = manga.displayMode,
        languageDisplay = rememberChapterLanguageDisplay(manga),
        thumbnails = rememberChapterThumbnailsShown(manga),
    )
    val actions = ChapterSheetActions(
        onUnread = viewModel::setUnreadFilter,
        onDownloaded = viewModel::setDownloadedFilter,
        onBookmarked = viewModel::setBookmarkedFilter,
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
        onSort = viewModel::setSorting,
        onDisplayMode = viewModel::setDisplayMode,
        onLanguageDisplay = { languagePreferences.setDisplay(manga, it) },
        onThumbnails = { setChapterThumbnailsShown(manga, it) },
        onReset = viewModel::resetToDefaultSettings,
        onSetAsDefault = viewModel::setCurrentSettingsAsDefault,
    )
    return state to actions
}
