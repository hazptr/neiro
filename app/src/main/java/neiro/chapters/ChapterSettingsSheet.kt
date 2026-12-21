package neiro.chapters

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import eu.kanade.domain.manga.model.downloadedFilter
import eu.kanade.tachiyomi.ui.manga.ChapterList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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
import tachiyomi.core.common.preference.TriState
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaUpdate

/**
 * The series page's chapter settings: [ChapterSheet] over [manga] and its [chapters]. The language, thumbnail and
 * uploads settings are Neiro's and set here; the rest go through Mihon's callbacks.
 *
 * @param onSortModeChanged Mihon's: selects a mode, or flips the direction of the current one.
 * @param onExcludedScanlatorsChanged Mihon's: sets the title's excluded scanlators.
 */
@Composable
fun ChapterSettingsSheet(
    onDismissRequest: () -> Unit,
    manga: Manga,
    chapters: List<ChapterList.Item>,
    downloadedOnly: Boolean,
    availableScanlators: Set<String>,
    excludedScanlators: Set<String>,
    onDownloadFilterChanged: (TriState) -> Unit,
    onUnreadFilterChanged: (TriState) -> Unit,
    onBookmarkedFilterChanged: (TriState) -> Unit,
    onExcludedScanlatorsChanged: (Set<String>) -> Unit,
    onSortModeChanged: (Long) -> Unit,
    onDisplayModeChanged: (Long) -> Unit,
    onSetAsDefault: (applyToExisting: Boolean) -> Unit,
    onResetToDefault: () -> Unit,
    sections: Set<ChapterSheetSection> = ChapterSheetSection.all,
) {
    val context = LocalContext.current
    val uploadsGraph = remember { context.metroGraph<ChapterUploadsGraph>() }
    val languagePreferences = remember { context.metroGraph<ChapterLanguageGraph>().chapterLanguagePreferences }
    val uploadsPreferences = uploadsGraph.chapterUploadsPreferences
    val key = SeriesKey.of(manga)

    val hiddenPreference = remember(key) { languagePreferences.hidden(manga) }
    val hidden by remember(key) { hiddenPreference.changes() }.collectAsState(hiddenPreference.get())
    val locale = appLocale()
    val languages = remember(chapters, locale) {
        ChapterLanguageFilter.labels(ChapterLanguageFilter.languages(chapters.map { it.chapter })) {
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
    val refresh = { refreshChapterList(uploadsGraph, manga) }
    val actions = ChapterSheetActions(
        onUnread = onUnreadFilterChanged,
        onDownloaded = onDownloadFilterChanged,
        onBookmarked = onBookmarkedFilterChanged,
        onLanguagesHidden = {
            hiddenPreference.set(it)
            refresh()
        },
        onOnePerChapter = { onePerChapter ->
            val newMode = if (onePerChapter) ChapterUploads.Mode.ONE_PER_CHAPTER else ChapterUploads.Mode.ALL_UPLOADS
            titleModePreference.set(newMode.name)
            refresh()
        },
        onGroupsHidden = onExcludedScanlatorsChanged,
        onGroupOrder = {
            titleOrderPreference.set(it)
            refresh()
        },
        onGroupsUseDefaults = {
            titleModePreference.delete()
            titleOrderPreference.delete()
            refresh()
        },
        onSort = onSortModeChanged,
        onDisplayMode = onDisplayModeChanged,
        onLanguageDisplay = { languagePreferences.setDisplay(manga, it) },
        onThumbnails = { setChapterThumbnailsShown(manga, it) },
        onReset = onResetToDefault,
        onSetAsDefault = onSetAsDefault,
    )
    ChapterSheet(state = state, actions = actions, onDismissRequest = onDismissRequest, sections = sections)
}

/**
 * The series screen filters its chapter list once per state, so settings saved here only show on its next update.
 * Writing the title's chapter flags back unchanged makes the database announce one.
 */
private fun refreshChapterList(graph: ChapterUploadsGraph, manga: Manga) {
    CoroutineScope(Dispatchers.IO).launch {
        val _ = runCatching {
            // Read again, so a sort or filter set since the screen's copy isn't written back over
            val flags = graph.mangaRepository.getMangaById(manga.id).chapterFlags
            graph.mangaRepository.update(MangaUpdate(manga.id) { chapterFlags = flags })
        }
    }
}
