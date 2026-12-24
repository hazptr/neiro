package neiro.chapters

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import eu.kanade.domain.manga.model.downloadedFilter
import eu.kanade.tachiyomi.ui.manga.MangaViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mihon.core.metro.metroGraph
import neiro.preview.ChapterLanguageFilter
import neiro.preview.ChapterLanguageGraph
import neiro.preview.appLocale
import neiro.preview.languageName
import neiro.preview.rememberChapterLanguageDisplay
import neiro.series.SeriesKey
import neiro.story.ChapterOrderPreferences
import neiro.story.rememberFromPlace
import neiro.thumbnails.rememberChapterThumbnailsShown
import neiro.thumbnails.setChapterThumbnailsShown
import neiro.uploads.ChapterUploads
import neiro.uploads.ChapterUploadsGraph
import neiro.uploads.GroupFacts
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaUpdate
import tachiyomi.domain.manga.repository.MangaRepository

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
fun rememberChapterSheetModel(
    viewModel: MangaViewModel,
    series: MangaViewModel.State.Success,
): ChapterSheetModel {
    val manga = series.manga
    val availableScanlators = series.availableScanlators
    val excludedScanlators = series.excludedScanlators
    val downloadedOnly = series.downloadedOnly
    val context = LocalContext.current
    val uploadsGraph = remember { context.metroGraph<ChapterUploadsGraph>() }
    val languagePreferences = remember { context.metroGraph<ChapterLanguageGraph>().chapterLanguagePreferences }
    val uploadsPreferences = uploadsGraph.chapterUploadsPreferences
    val key = SeriesKey.of(manga)
    val scope = rememberCoroutineScope()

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
    val blocked by remember { uploadsPreferences.blockedGroups.changes() }
        .collectAsState(uploadsPreferences.blockedGroups.get())
    val mode = ChapterUploads.Mode.entries.firstOrNull { it.name == titleMode } ?: globalMode
    // What each group has, and its first appearance in the site's order, which sort unranked groups. The rows wait for
    // them, so the list doesn't reorder under the user
    val facts by produceState<GroupFacts?>(null, manga.id, availableScanlators, hidden, series.chapters.size) {
        value = withContext(Dispatchers.IO) {
            GroupFacts.of(uploadsGraph.chapterRepository.getChapterByMangaId(manga.id), hidden) {
                it.url in series.listFilter.keptUrls
            }
        }
    }
    val ranking = titleOrder.ifEmpty { preferred }
    val groupRows = remember(availableScanlators, excludedScanlators, ranking, facts) {
        // An exclusion no chapter names, like a joint credit stored whole by older versions, still hides chapters
        facts?.let {
            sortGroupRows(availableScanlators + excludedScanlators, ranking, it.siteOrder, it.coverage)
        }
    }

    val fromPlace = rememberFromPlace(manga)
    val shows = remember(series.chapters, series.listed) {
        GroupFacts.credits(series.chapters.asSequence().map { it.chapter }.filter { it.id !in series.listed.hidden })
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
        fromPlace = fromPlace,
        displayMode = manga.displayMode,
        languageDisplay = rememberChapterLanguageDisplay(manga),
        thumbnails = rememberChapterThumbnailsShown(manga),
        preferred = remember(preferred) { preferred.mapTo(HashSet(), ChapterUploads::normalized) },
        blocked = remember(blocked) { blocked.mapTo(HashSet(), ChapterUploads::normalized) },
        facts = facts,
        shows = shows,
        usualGroup = remember(mode, availableScanlators, shows) { usualGroup(mode, availableScanlators, shows) },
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
            ChapterOrderPreferences.instance.set(manga, false)
            if (sorting != manga.sorting) viewModel.setSorting(sorting)
        },
        onDirection = { descending ->
            ChapterOrderPreferences.instance.set(manga, false)
            // Mihon's view model flips the direction of the mode it has
            if (descending != manga.sortDescending()) viewModel.setSorting(manga.sorting)
        },
        onFromPlace = { ChapterOrderPreferences.instance.set(manga, true) },
        onDisplayMode = viewModel::setDisplayMode,
        onLanguageDisplay = { languagePreferences.setDisplay(manga, it) },
        onThumbnails = { setChapterThumbnailsShown(manga, it) },
        onClearFilters = {
            hiddenPreference.delete()
            scope.launch(NonCancellable + Dispatchers.IO) { uploadsGraph.mangaRepository.clearFilters(manga) }
        },
        onReset = viewModel::resetToDefaultSettings,
        onSetAsDefault = viewModel::setCurrentSettingsAsDefault,
    )
    return state to actions
}

/** All of [manga]'s Show filters off at once: Mihon's setters each write the flags they were given. */
private suspend fun MangaRepository.clearFilters(manga: Manga) {
    val filters = Manga.CHAPTER_UNREAD_MASK or Manga.CHAPTER_DOWNLOADED_MASK or Manga.CHAPTER_BOOKMARKED_MASK
    val _ = update(MangaUpdate(manga.id) { chapterFlags = manga.chapterFlags and filters.inv() })
}

private fun Iterable<String>.without(group: String): List<String> =
    filterNot { ChapterUploads.normalized(it) == ChapterUploads.normalized(group) }
