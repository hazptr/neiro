package neiro.downloads

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.util.formatChapterNumber
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.ui.updates.UpdatesItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import neiro.chapters.chapterNumber
import neiro.look.AlertDialog
import neiro.preview.ChapterRow
import neiro.story.ChapterWork
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.LabeledCheckbox
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import eu.kanade.presentation.library.DeleteLibraryMangaDialog as MihonDeleteLibraryMangaDialog
import eu.kanade.presentation.manga.components.DeleteChaptersDialog as MihonDeleteChaptersDialog
import eu.kanade.presentation.updates.UpdatesDeleteConfirmationDialog as MihonUpdatesDeleteConfirmationDialog

/** [manga]'s kept rows in its chapter list by URL, updated as they change; null until they are read. */
@Composable
fun rememberNotOnSource(manga: Manga): Map<String, KeptRow>? {
    val changes = remember(manga.source, manga.url) { NotOnSource.store.shownChanges(manga) }
    val rows by changes.collectAsState(
        initial = remember(manga.source, manga.url) { NotOnSource.store.shownSoFar(manga) },
    )
    return rows
}

/**
 * The series page's delete confirmation: Mihon's, unless some of [chapters] are kept rows, which then leave the list.
 * "Delete Ch. 12.5? It will leave the list."
 */
@Composable
fun DeleteChaptersDialog(manga: Manga, chapters: List<Chapter>, onDismissRequest: () -> Unit, onConfirm: () -> Unit) {
    val marked = rememberNotOnSource(manga) ?: return
    val deleting = remember(chapters, marked) { NotOnSource.deleting(manga, chapters, marked.keys) }
    val markedCount = deleting.count { (_, isMarked) -> isMarked }
    if (markedCount == 0) {
        MihonDeleteChaptersDialog(onDismissRequest = onDismissRequest, onConfirm = onConfirm)
        return
    }
    NotOnSourceDeleteDialog(
        count = deleting.size,
        markedCount = markedCount,
        title = deleting.singleOrNull()?.let { (chapter) -> chapterTitle(manga, chapter) },
        onDismissRequest = onDismissRequest,
        onConfirm = onConfirm,
    )
}

/** The Updates screen's delete confirmation, as [DeleteChaptersDialog]. */
@Composable
fun UpdatesDeleteConfirmationDialog(items: List<UpdatesItem>, onDismissRequest: () -> Unit, onConfirm: () -> Unit) {
    val deleting by produceState<List<Pair<UpdatesItem, Boolean>>?>(null, items) {
        value = NotOnSource.deleting(items)
    }
    val toDelete = deleting ?: return
    val markedCount = toDelete.count { (_, isMarked) -> isMarked }
    if (markedCount == 0) {
        MihonUpdatesDeleteConfirmationDialog(onDismissRequest = onDismissRequest, onConfirm = onConfirm)
        return
    }
    NotOnSourceDeleteDialog(
        count = toDelete.size,
        markedCount = markedCount,
        title = toDelete.singleOrNull()?.first?.update?.chapterName,
        onDismissRequest = onDismissRequest,
        onConfirm = onConfirm,
    )
}

/**
 * The library's Remove dialog: Mihon's, unless some of [manga]'s chapters are kept rows; ticking "Downloaded
 * chapters" then says they leave the list.
 */
@Composable
fun DeleteLibraryMangaDialog(
    manga: List<Manga>,
    containsLocalManga: Boolean,
    onDismissRequest: () -> Unit,
    onConfirm: (Boolean, Boolean) -> Unit,
) {
    val markedCount = produceState<Int?>(null, manga) {
        value = withContext(Dispatchers.IO) {
            manga.filter { NotOnSource.kept(it).isNotEmpty() }.sumOf { NotOnSource.markedCount(it) }
        }
    }.value ?: return
    if (markedCount == 0 || containsLocalManga) {
        MihonDeleteLibraryMangaDialog(containsLocalManga, onDismissRequest, onConfirm)
        return
    }
    var fromLibrary by remember { mutableStateOf(false) }
    var downloads by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismissRequest,
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text(text = stringResource(MR.strings.action_cancel))
            }
        },
        confirmButton = {
            TextButton(
                enabled = fromLibrary || downloads,
                onClick = {
                    onDismissRequest()
                    onConfirm(fromLibrary, downloads)
                },
            ) {
                Text(text = stringResource(MR.strings.action_ok))
            }
        },
        title = { Text(text = stringResource(MR.strings.action_remove)) },
        text = {
            Column {
                LabeledCheckbox(
                    label = stringResource(MR.strings.manga_from_library),
                    checked = fromLibrary,
                    onCheckedChange = { fromLibrary = it },
                )
                LabeledCheckbox(
                    label = stringResource(MR.strings.downloaded_chapters),
                    checked = downloads,
                    onCheckedChange = { downloads = it },
                )
                if (downloads) {
                    Text(
                        text = pluralStringResource(MR.plurals.neiro_not_on_source_leave, markedCount, markedCount),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }
        },
    )
}

/** Whether a row's download button does anything: a kept row's source can't download it again. */
fun downloadIndicatorEnabled(row: ChapterRow, state: Download.State): Boolean =
    !(row.kept != null && state == Download.State.NOT_DOWNLOADED)

/** [chapter]'s title as its row on the series page shows it. */
@Composable
private fun chapterTitle(manga: Manga, chapter: Chapter): String {
    if (manga.displayMode == Manga.CHAPTER_DISPLAY_NUMBER) {
        return stringResource(MR.strings.display_mode_chapter, formatChapterNumber(chapter.chapterNumber))
    }
    return chapter.name
}

@Composable
private fun NotOnSourceDeleteDialog(
    count: Int,
    markedCount: Int,
    title: String?,
    onDismissRequest: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        dismissButton = {
            TextButton(onClick = onDismissRequest) {
                Text(text = stringResource(MR.strings.action_cancel))
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onDismissRequest()
                    onConfirm()
                },
            ) {
                Text(text = stringResource(MR.strings.action_delete))
            }
        },
        title = {
            Text(
                text = if (title != null) {
                    stringResource(MR.strings.neiro_not_on_source_delete_title, title)
                } else {
                    pluralStringResource(MR.plurals.neiro_not_on_source_delete_chapters, count, count)
                },
            )
        },
        text = {
            Text(
                text = if (count == 1) {
                    stringResource(MR.strings.neiro_not_on_source_delete_one)
                } else {
                    pluralStringResource(MR.plurals.neiro_not_on_source_delete_some, markedCount, markedCount)
                },
            )
        },
    )
}

/**
 * How many downloaded chapters of [manga] (kept ones the source no longer lists included) the active chapter
 * filters and the series' excluded groups hide.
 */
@Composable
internal fun rememberHiddenDownloads(manga: Manga, work: ChapterWork): Int {
    // Excluded groups' chapters never reach the list
    val excluded by produceState(0, manga.id, work.leftOut) {
        value = withContext(Dispatchers.IO) { excludedDownloads(manga, work.leftOut) }
    }
    return work.hiddenDownloads + excluded
}
