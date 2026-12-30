package neiro.story

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.domain.chapter.model.toSChapter
import eu.kanade.presentation.components.DropdownMenu
import eu.kanade.presentation.components.DropdownMenuItem
import eu.kanade.presentation.manga.components.ChapterDownloadAction
import eu.kanade.presentation.manga.components.ChapterDownloadIndicator
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.ui.manga.ChapterList
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import eu.kanade.tachiyomi.ui.webview.WebViewActivity
import kotlinx.coroutines.launch
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Public
import mihon.icons.materialsymbols.roundedfilled.PlayArrow
import mihon.icons.materialsymbols.roundedfilled.VisibilityOff
import neiro.home.movingCoverColors
import neiro.look.Rail
import neiro.look.appLook
import neiro.look.grouped
import neiro.look.uncovered
import neiro.preview.ChapterRow
import neiro.uploads.ChapterUploads
import neiro.uploads.RAIL
import neiro.uploads.SeriesUploads
import neiro.uploads.ShownUploads
import neiro.uploads.UploadLine
import neiro.uploads.UploadPicks
import neiro.uploads.set
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.asMangaCover
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource

/** "+2" on a chapter with two other uploads; lists them under its row. */
@Composable
internal fun UploadsMark(count: Int, isOpen: Boolean, onClick: () -> Unit) {
    val said = pluralStringResource(MR.plurals.neiro_uploads_more, count, count)
    val state = stringResource(if (isOpen) MR.strings.neiro_story_fold else MR.strings.neiro_story_unfold)
    Box(
        modifier = Modifier
            .clip(MaterialTheme.shapes.extraLarge)
            .clickable(role = Role.Button, onClickLabel = state, onClick = onClick)
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .semantics { contentDescription = said },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "+${grouped(count)}",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

/** What stands under a chapter's row: its uploads while they are open, and what isn't listed after it. */
@Composable
fun UnderRow(
    story: Story,
    row: ChapterRow,
    item: ChapterList.Item,
    onDownload: ((List<ChapterList.Item>, ChapterDownloadAction) -> Unit)?,
    downloadProgress: (Long) -> Int,
) {
    val uploads = row.uploads
    val part = uploads?.let(story.view::partOf)
    if (uploads != null && story.view.lists(uploads)) {
        val opens = if (part == null) Modifier else Modifier.uncovered(0.dp) { part.share }
        Column(story.view.placeOf(uploads).on.then(opens)) {
            Uploads(story, row, item, uploads, onDownload, downloadProgress)
        }
    }
    val lines = story.list.after(item.id)
    if (lines.isNotEmpty()) {
        Column(story.view.unfolds.under(part)) { lines.forEach { StoryLineRow(story, it) } }
    }
}

@Composable
private fun Uploads(
    story: Story,
    row: ChapterRow,
    item: ChapterList.Item,
    uploads: SeriesUploads,
    onDownload: ((List<ChapterList.Item>, ChapterDownloadAction) -> Unit)?,
    downloadProgress: (Long) -> Int,
) {
    val (state, actions) = story.sheet
    val pick: (Chapter?) -> Unit = { picked ->
        // The row may go with the upload it showed
        ShownUploads.graph.appScope.launch { UploadPicks.set(uploads.manga, uploads.all, picked) }
    }
    val read = item.chapter.read
    val container = movingCoverColors(uploads.manga.asMangaCover()).container

    // Under the last chapter the line goes as far as the last upload
    fun rail(isLast: Boolean) = Rail(
        above = true,
        below = row.readBelow != null || !isLast,
        done = read,
        doneAbove = read,
        doneBelow = read,
        color = container,
        isAtEnd = story.isAtEnd,
    )
    if (row.isPicked) {
        LineWord(rail(isLast = false), stringResource(MR.strings.neiro_uploads_automatic)) { pick(null) }
    }
    val group = item.chapter.scanlators.firstOrNull()
        ?.takeIf { row.isPicked && !(state.groupsOwnChoice && state.groupRows?.firstOrNull() == it) }
    // The same order whichever is picked
    val sorted = remember(uploads, state.facts) {
        uploads.all.sortedWith(
            compareByDescending<Chapter> { coverageOf(story, it)?.chapters ?: 0 }.thenBy { it.sourceOrder },
        )
    }
    sorted.forEach { upload ->
        var isOpen by remember(upload.id) { mutableStateOf(false) }
        val coverage = coverageOf(story, upload)
        Box {
            UploadLine(
                upload = upload,
                isShown = upload.id == item.id,
                rail = rail(isLast = upload == sorted.last() && group == null),
                facts = listOfNotNull(
                    coverage?.let { stringResource(MR.strings.neiro_uploads_coverage, it.chapters, it.total) },
                ),
                onClick = { if (upload.id != item.id || !row.isPicked) pick(upload) },
                onLongClick = { isOpen = true },
            ) {
                val listed = remember(story.state.chapters, upload.id) {
                    story.state.chapters.firstOrNull { it.id == upload.id }
                }
                if (listed != null && onDownload != null && story.state.source is HttpSource) {
                    ChapterDownloadIndicator(
                        enabled = !story.state.isAnySelected,
                        downloadStateProvider = { listed.downloadState },
                        downloadProgressProvider = { downloadProgress(upload.id) },
                        onClick = { onDownload(listOf(listed), it) },
                        chapterId = upload.id,
                    )
                }
            }
            UploadMenu(story, upload, isOpen) { isOpen = false }
        }
    }
    if (group != null) {
        LineWord(rail(isLast = true), stringResource(MR.strings.neiro_uploads_whole_series, group)) {
            actions.onGroupOrder(listOf(group) + state.groupRows.orEmpty().filterNot { it == group })
        }
    }
}

private fun coverageOf(story: Story, upload: Chapter) = story.sheet.first.facts?.coverage?.get(
    ChapterUploads.normalized(ChapterUploads.filterGroupsOf(upload).first()),
)

@Composable
private fun UploadMenu(story: Story, upload: Chapter, isOpen: Boolean, onDismissRequest: () -> Unit) {
    val context = LocalContext.current
    val (state, actions) = story.sheet
    DropdownMenu(expanded = isOpen, onDismissRequest = onDismissRequest) {
        DropdownMenuItem(
            text = { Text(stringResource(MR.strings.neiro_uploads_read_once)) },
            icon = MaterialSymbols.RoundedFilled.PlayArrow,
            onClick = {
                onDismissRequest()
                context.startActivity(ReaderActivity.newIntent(context, upload.mangaId, upload.id))
            },
        )
        val source = story.state.source as? HttpSource
        if (source != null) {
            DropdownMenuItem(
                text = { Text(stringResource(MR.strings.action_open_in_web_view)) },
                icon = MaterialSymbols.Rounded.Public,
                onClick = {
                    onDismissRequest()
                    val url = runCatching {
                        source.getChapterUrl(upload.toSChapter())
                    }.getOrDefault(source.getHomeUrl())
                    context.startActivity(WebViewActivity.newIntent(context, url, source.id, story.manga.title))
                },
            )
        }
        DropdownMenuItem(
            text = { Text(stringResource(MR.strings.neiro_uploads_hide_group)) },
            icon = MaterialSymbols.RoundedFilled.VisibilityOff,
            onClick = {
                onDismissRequest()
                actions.onGroupsHidden(state.hiddenGroups + ChapterUploads.filterGroupsOf(upload))
            },
        )
    }
}

/** A word among the uploads that isn't one. */
@Composable
private fun LineWord(rail: Rail, text: String, onClick: () -> Unit) {
    val look = appLook
    Box(
        Modifier
            .then(look.rail(rail, look.margin + RAIL))
            .clickable(role = Role.Button, onClick = onClick)
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(
                start = look.uploadStart(rail),
                end = look.margin + if (rail.isAtEnd) look.railRoom else 0.dp,
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            text = text,
            color = MaterialTheme.colorScheme.primary,
            style = look.fitted(MaterialTheme.typography.labelLarge, text),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
