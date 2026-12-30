package neiro.chapters

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import eu.kanade.domain.manga.model.downloadedFilter
import eu.kanade.tachiyomi.ui.manga.MangaViewModel
import kotlinx.coroutines.launch
import mihon.core.metro.metroGraph
import neiro.library.SeriesKey
import neiro.preview.ChapterLanguageDisplay
import neiro.preview.ChapterLanguageGraph
import neiro.story.ChapterOrderPreferences
import neiro.story.ChapterWork
import neiro.thumbnails.rememberChapterThumbnailsShown
import neiro.thumbnails.setChapterThumbnailsShown
import neiro.uploads.ChapterUploads
import neiro.uploads.ChapterUploadsGraph
import neiro.uploads.ChapterUploadsPreferences
import tachiyomi.core.common.preference.TriState
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaUpdate
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.presentation.core.util.collectAsState

/** What the title and the app are set to list of a series' chapters, and in whose upload. */
internal class ChapterSettings(
    val hidden: Set<String>,
    val titleMode: String,
    val titleOrder: List<String>,
    val preferred: List<String>,
    val mode: ChapterUploads.Mode,
) {
    val ranking: List<String> = ChapterUploadsPreferences.effectiveOrder(titleOrder, preferred)
}

/** The [ChapterSettings] of [manga] as they are now. */
internal fun chapterSettings(context: Context, manga: Manga): ChapterSettings {
    val uploads = context.metroGraph<ChapterUploadsGraph>().chapterUploadsPreferences
    val titleMode = uploads.titleMode(manga).get()
    return ChapterSettings(
        hidden = context.metroGraph<ChapterLanguageGraph>().chapterLanguagePreferences.hidden(manga).get(),
        titleMode = titleMode,
        titleOrder = uploads.titleOrder(manga).get(),
        preferred = uploads.preferredGroups.get(),
        mode = ChapterUploadsPreferences.effectiveMode(titleMode, uploads.mode.get()),
    )
}

@Composable
internal fun rememberChapterSettings(manga: Manga): ChapterSettings {
    val context = LocalContext.current
    val languages = remember { context.metroGraph<ChapterLanguageGraph>().chapterLanguagePreferences }
    val uploads = remember { context.metroGraph<ChapterUploadsGraph>().chapterUploadsPreferences }
    val key = SeriesKey.of(manga)
    val hidden by remember(key) { languages.hidden(manga) }.collectAsState()
    val titleMode by remember(key) { uploads.titleMode(manga) }.collectAsState()
    val titleOrder by remember(key) { uploads.titleOrder(manga) }.collectAsState()
    val globalMode by uploads.mode.collectAsState()
    val preferred by uploads.preferredGroups.collectAsState()
    val mode = ChapterUploadsPreferences.effectiveMode(titleMode, globalMode)
    return ChapterSettings(hidden, titleMode, titleOrder, preferred, mode)
}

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
    val context = LocalContext.current
    val uploadsGraph = remember { context.metroGraph<ChapterUploadsGraph>() }
    val languagePreferences = remember { context.metroGraph<ChapterLanguageGraph>().chapterLanguagePreferences }
    val uploadsPreferences = uploadsGraph.chapterUploadsPreferences
    val key = SeriesKey.of(manga)

    val hiddenPreference = remember(key) { languagePreferences.hidden(manga) }
    val titleModePreference = remember(key) { uploadsPreferences.titleMode(manga) }
    val titleOrderPreference = remember(key) { uploadsPreferences.titleOrder(manga) }
    val settings = rememberChapterSettings(manga)
    val (titleMode, titleOrder, preferred) = Triple(settings.titleMode, settings.titleOrder, settings.preferred)
    val mode = settings.mode
    val blocked by uploadsPreferences.blockedGroups.collectAsState()

    val state = ChapterSheetState(
        unread = manga.unreadFilter,
        downloaded = manga.downloadedFilter(downloadedOnly),
        downloadedLocked = downloadedOnly,
        bookmarked = manga.bookmarkedFilter,
        languages = work.labels,
        hiddenLanguages = settings.hidden,
        groups = GroupsSummary.of(mode, availableScanlators, excludedScanlators),
        groupRows = work.groupRows,
        hiddenGroups = excludedScanlators,
        groupsOwnChoice = titleMode.isNotEmpty() || titleOrder.isNotEmpty(),
        sorting = manga.sorting,
        sortDescending = manga.sortDescending(),
        fromPlace = work.input.fromPlace,
        displayMode = manga.displayMode,
        languageDisplay = rememberChapterLanguageDisplay(manga),
        thumbnails = rememberChapterThumbnailsShown(manga),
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
        onLocked = { LockedFilterPreferences.instance.set(manga, it) },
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
            LockedFilterPreferences.instance.set(manga, TriState.DISABLED)
            uploadsGraph.appScope.launch { uploadsGraph.mangaRepository.clearFilters(manga) }
        },
        onReset = viewModel::resetToDefaultSettings,
        onSetAsDefault = viewModel::setCurrentSettingsAsDefault,
    )
    return state to actions
}

/** All of [manga]'s Show filters that are Mihon's off at once: Mihon's setters each write the flags they were given. */
internal suspend fun MangaRepository.clearFilters(manga: Manga) {
    val filters = Manga.CHAPTER_UNREAD_MASK or Manga.CHAPTER_DOWNLOADED_MASK or Manga.CHAPTER_BOOKMARKED_MASK
    val _ = update(MangaUpdate(manga.id) { chapterFlags = manga.chapterFlags and filters.inv() })
}

private fun Iterable<String>.without(group: String): List<String> =
    filterNot { ChapterUploads.normalized(it) == ChapterUploads.normalized(group) }

/** How [manga]'s chapter rows name their language, following its choice and the default. */
@Composable
private fun rememberChapterLanguageDisplay(manga: Manga): ChapterLanguageDisplay {
    val context = LocalContext.current
    val preferences = remember { context.metroGraph<ChapterLanguageGraph>().chapterLanguagePreferences }
    val key = SeriesKey.of(manga)
    val flow = remember(key) { preferences.displayChanges(manga) }
    val initial = remember(key) { preferences.display(manga) }
    return flow.collectAsState(initial).value
}
