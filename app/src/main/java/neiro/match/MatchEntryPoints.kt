package neiro.match

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.components.DropdownMenu
import eu.kanade.presentation.components.DropdownMenuItem
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.ui.manga.ChapterList
import eu.kanade.tachiyomi.ui.manga.MangaViewModel
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.CheckBox
import mihon.icons.materialsymbols.rounded.Close
import mihon.icons.materialsymbols.rounded.Link
import neiro.chapters.ChapterPicker
import neiro.downloads.KeptRow
import neiro.downloads.rememberNotOnSource
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource

/** Whether [item] is an unmatched download ([isUnmatched]), as the series page lists it. */
private fun unmatched(item: ChapterList.Item, kept: Map<String, KeptRow>): Boolean =
    isUnmatched(item.chapter, kept, item.downloadState == Download.State.DOWNLOADED)

/**
 * Under the chapter list header, while the series has unmatched downloads (the excluded groups' left out, as in the
 * list): a chip per source they came from, "12 unmatched from X", opening the Match sheet for those rows ([enabled]:
 * not while selecting). Its close action hides the chips of this series until a later migration brings new
 * unmatched rows ([MatchDismissals]); a source whose rows are all older than that shows none.
 */
@Composable
internal fun UnmatchedChips(state: MangaViewModel.State.Success, enabled: Boolean) {
    val kept = rememberNotOnSource(state.manga)
    val graph = remember { matchGraph() }
    val dismissed = remember(state.manga.source, state.manga.url) { graph.matchDismissals.dismissedUpTo(state.manga) }
    val dismissedUpTo by remember(dismissed) { dismissed.changes() }.collectAsState(dismissed.get())
    val bySource = remember(state.chapters, kept) {
        state.chapters.filter { unmatched(it, kept) }.groupBy { kept.getValue(it.chapter.url).origin.orEmpty() }
    }
    bySource.forEach { (origin, rows) ->
        val ids = rows.map { it.id }
        if (!MatchDismissals.shown(ids, dismissedUpTo)) return@forEach
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = enabled) { graph.matchRequests.open(MatchRequest.Sheet(state.manga.id, origin)) }
                .padding(start = 16.dp),
        ) {
            Text(
                text = pluralStringResource(MR.plurals.neiro_match_unmatched_from, rows.size, rows.size, origin),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = { graph.matchDismissals.dismiss(state.manga, bySource.values.flatten().map { it.id }) },
                enabled = enabled,
            ) {
                Icon(
                    imageVector = MaterialSymbols.Rounded.Close,
                    contentDescription = stringResource(MR.strings.action_close),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

/**
 * The long press of a chapter row: on an unmatched download while nothing is selected, a menu with Match to chapter…
 * and Select (what a long press does elsewhere, [select]); otherwise [select]. The menu is anchored to the row.
 */
@Composable
fun rowLongClick(
    item: ChapterList.Item,
    notOnSource: Map<String, KeptRow>,
    anySelected: Boolean,
    select: () -> Unit,
): () -> Unit {
    var open by rememberSaveable(item.id) { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current
    val offered = !anySelected && unmatched(item, notOnSource)
    if (offered) {
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(MR.strings.neiro_match_to_chapter)) },
                icon = MaterialSymbols.Rounded.Link,
                onClick = {
                    open = false
                    matchGraph().matchRequests.open(MatchRequest.Row(item.chapter.mangaId, item.id))
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(MR.strings.neiro_match_select)) },
                icon = MaterialSymbols.Rounded.CheckBox,
                onClick = {
                    open = false
                    select()
                },
            )
        }
    }
    return {
        if (offered) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            open = true
        } else {
            select()
        }
    }
}

/** The Match sheet or Match to chapter… asked for ([MatchRequests]), over whatever screen is open. */
@Composable
fun MatchSheetHost() {
    val graph = remember { matchGraph() }
    val request by graph.matchRequests.open.collectAsState()
    when (val current = request) {
        null -> Unit
        is MatchRequest.Sheet -> key(current) { MatchSheetFor(graph, current) }
        is MatchRequest.Row -> key(current) { RowPickerFor(graph, current) }
    }
}

/** [request]'s sheet once its rows are read; closed at once when there is nothing to match. */
@Composable
private fun MatchSheetFor(graph: NeiroMatchGraph, request: MatchRequest.Sheet) {
    val loaded by produceState<Loaded<MatchSheetData>?>(null) { value = Loaded(graph.matchDownloads.sheet(request)) }
    val data = (loaded ?: return).data
    if (data == null) {
        LaunchedEffect(Unit) { graph.matchRequests.close(request) }
        return
    }
    MatchSheet(
        data = data,
        onMatch = { moves ->
            graph.matchDownloads.match(data.mangaId, moves)
            graph.matchRequests.close(request)
        },
        onDismiss = { graph.matchRequests.close(request) },
    )
}

/** Match to chapter… for [request]'s row: the chapters likeliest first; a pick matches that one row. */
@Composable
private fun RowPickerFor(graph: NeiroMatchGraph, request: MatchRequest.Row) {
    val loaded by produceState<Loaded<RowChoices>?>(null) { value = Loaded(graph.matchDownloads.rowChoices(request)) }
    val choices = (loaded ?: return).data
    if (choices == null) {
        LaunchedEffect(Unit) { graph.matchRequests.close(request) }
        return
    }
    ChapterPicker(
        chapters = choices.chapters,
        selected = null,
        title = stringResource(MR.strings.neiro_match_to_chapter),
        onDismiss = { graph.matchRequests.close(request) },
        onPick = { chapter ->
            graph.matchDownloads.match(choices.mangaId, listOf(DownloadMove(choices.row, chapter)))
            graph.matchRequests.close(request)
        },
    )
}

/** What a request read; null [data]: nothing to show. */
private class Loaded<T>(val data: T?)
