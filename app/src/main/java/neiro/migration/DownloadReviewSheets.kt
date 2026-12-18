package neiro.migration

import android.content.Context
import android.graphics.BitmapFactory
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.hippo.unifile.UniFile
import eu.kanade.presentation.components.AdaptiveSheet
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import eu.kanade.tachiyomi.util.lang.compareToCaseInsensitiveNaturalOrder
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import logcat.LogPriority
import mihon.core.archive.archiveReader
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.ArrowDownward
import mihon.icons.materialsymbols.rounded.Check
import mihon.icons.materialsymbols.rounded.KeyboardArrowLeft
import mihon.icons.materialsymbols.rounded.KeyboardArrowRight
import mihon.icons.materialsymbols.rounded.OpenInNew
import mihon.icons.materialsymbols.rounded.Search
import neiro.uploads.ChapterUploads
import tachiyomi.core.common.storage.extension
import tachiyomi.core.common.util.system.ImageUtil
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import java.io.InputStream

/**
 * The "Move to" sheet: the new entry's chapters for [row], the same chapter number first (only those while that chip
 * is on; it starts off when the row moves onto another number), with Skip on top. Chapters with a copy are marked
 * Downloaded (picking one replaces it), ones another download goes to Taken (picking one takes it from that download).
 */
@Composable
internal fun TargetPicker(
    review: DownloadReview,
    state: ReviewState,
    row: ReviewRow,
    onDismiss: () -> Unit,
    onPick: (Chapter?) -> Unit,
) {
    val old = row.old
    val number = old.chapterNumber.takeIf { old.isRecognizedNumber }
    fun hasNumber(chapter: Chapter) = number != null && chapter.isRecognizedNumber && chapter.chapterNumber == number
    val anyWithNumber = remember(review) { review.targets.any(::hasNumber) }
    // A pick of another number stays in view, selected
    val current = row.target?.takeIf { row.onto }
    var sameNumber by rememberSaveable { mutableStateOf(anyWithNumber && (current == null || hasNumber(current))) }
    var query by rememberSaveable { mutableStateOf("") }
    val taken = remember(state) {
        state.rows.filter { it.onto && it.old.id != old.id }.mapNotNullTo(HashSet()) { it.target?.id }
    }
    val shown = remember(review, sameNumber, query) {
        review.targets
            .filter { chapter ->
                (!sameNumber || hasNumber(chapter)) &&
                    (
                        query.isBlank() ||
                            chapter.name.contains(query.trim(), ignoreCase = true) ||
                            ChapterUploads.groupsOf(chapter).any { it.contains(query.trim(), ignoreCase = true) }
                        )
            }
            .sortedBy { if (hasNumber(it)) 0 else 1 }
    }
    val downloadedText = stringResource(MR.strings.neiro_download_review_downloaded)
    val takenText = stringResource(MR.strings.neiro_download_review_taken)

    AdaptiveSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.padding(vertical = 16.dp)) {
            Text(
                text = stringResource(MR.strings.neiro_download_review_pick),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
            Text(
                text = old.name + " · " + groupLabel(old),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 24.dp),
            )
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource(MR.strings.action_search)) },
                leadingIcon = { Icon(MaterialSymbols.Rounded.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
            if (anyWithNumber && number != null) {
                FilterChip(
                    selected = sameNumber,
                    onClick = { sameNumber = !sameNumber },
                    label = {
                        Text(stringResource(MR.strings.neiro_download_review_chapter_number, formatNumber(number)))
                    },
                    leadingIcon = if (sameNumber) {
                        { Icon(MaterialSymbols.Rounded.Check, contentDescription = null, Modifier.size(18.dp)) }
                    } else {
                        null
                    },
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            LazyColumn(modifier = Modifier.weight(1f, fill = false)) {
                item(key = "skip") {
                    PickRow(
                        selected = !row.onto,
                        title = stringResource(MR.strings.neiro_download_review_skip),
                        subtitle = if (review.copy) {
                            null
                        } else {
                            stringResource(MR.strings.neiro_download_review_not_moved) + " · " +
                                stringResource(notMovedLabel(state.notMoved))
                        },
                        onClick = { onPick(null) },
                    )
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                }
                if (shown.isEmpty()) {
                    item(key = "empty") {
                        Text(
                            text = stringResource(MR.strings.neiro_download_review_no_chapters),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(24.dp),
                        )
                    }
                }
                items(shown, key = { it.id }) { chapter ->
                    PickRow(
                        selected = row.onto && row.target?.id == chapter.id,
                        title = chapter.name,
                        subtitle = listOfNotNull(
                            groupLabel(chapter),
                            downloadedText.takeIf { chapter.id in review.targetDownloaded },
                            takenText.takeIf { chapter.id in taken },
                        ).joinToString(" · "),
                        onClick = { onPick(chapter) },
                    )
                }
            }
        }
    }
}

@Composable
private fun PickRow(selected: Boolean, title: String, subtitle: String?, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(end = 12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun formatNumber(number: Double): String =
    if (number % 1.0 == 0.0) number.toLong().toString() else number.toString()

internal fun notMovedLabel(action: NotMovedAction) = when (action) {
    NotMovedAction.KEEP -> MR.strings.neiro_download_review_keep
    NotMovedAction.DELETE -> MR.strings.neiro_download_review_delete
    NotMovedAction.TO_LOCAL -> MR.strings.neiro_download_review_to_local
}

/**
 * Both copies of a download that has two: the one coming in above the one already there (on the new entry, or in
 * Local), with pages, size and date, differences highlighted, and the row's choice. ‹ › step through every such
 * download of this entry.
 */
@Composable
internal fun CompareSheet(
    review: DownloadReview,
    state: ReviewState,
    start: Pair<Long, Boolean>,
    onChange: (Set<Long>, (ReviewState) -> ReviewState) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val conflicts = remember(state) {
        state.rows.filter { it.move.targetDownloaded }.map { it.old.id to false } +
            state.localRows(review).map { it.old.id to true }
    }
    var shown by remember { mutableStateOf(start) }
    val index = conflicts.indexOf(shown)
    if (index < 0) {
        // A choice here took the row out of the conflicts (it lost the copy it was compared with): the sheet closes
        // rather than showing another row
        LaunchedEffect(Unit) { onDismiss() }
        return
    }
    val (oldId, local) = conflicts[index]
    val row = state.rows.first { it.old.id == oldId }
    val sides by produceState<CompareSides?>(null, oldId, local, row.target?.id) { value = review.sides(row, local) }
    val incoming by produceState<ChapterPreview?>(null, sides) {
        value = sides?.incoming?.let { withContext(Dispatchers.IO) { ChapterPreview.load(context, it.file) } }
    }
    val existing by produceState<ChapterPreview?>(null, sides) {
        value = sides?.existing?.let { withContext(Dispatchers.IO) { ChapterPreview.load(context, it.file) } }
    }
    // Byte for byte the same: sizes first, a hash only when they match
    val identical by produceState(false, sides) {
        val a = sides?.incoming?.file
        val b = sides?.existing?.file
        value = a != null && b != null && withContext(Dispatchers.IO) { migrationGraph().downloadFiles.identical(a, b) }
    }
    val localChoice = state.localChoice(oldId)
    val incomingFate = when {
        local -> when {
            localChoice != LocalChoice.KEEP_LOCAL -> null
            // Identical: already in Local
            state.inLocalByDefault(oldId) -> Destination.LOCAL
            else -> Destination.DELETE
        }
        row.onto -> null
        else -> destinationOf(row, state, review, state.fileShares(review))
    }
    val existingFate = when {
        local -> if (localChoice == LocalChoice.KEEP_NEW) Destination.DELETE else null
        row.onto -> Destination.DELETE
        else -> null
    }

    AdaptiveSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = row.old.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(
                            if (local) {
                                MR.strings.neiro_download_review_in_local
                            } else {
                                MR.strings.neiro_download_review_downloaded_there
                            },
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (conflicts.size > 1) {
                    IconButton(onClick = { shown = conflicts[(index - 1 + conflicts.size) % conflicts.size] }) {
                        Icon(
                            MaterialSymbols.Rounded.KeyboardArrowLeft,
                            contentDescription = stringResource(MR.strings.neiro_download_review_previous),
                        )
                    }
                    Text("${index + 1}/${conflicts.size}", style = MaterialTheme.typography.bodyMedium)
                    IconButton(onClick = { shown = conflicts[(index + 1) % conflicts.size] }) {
                        Icon(
                            MaterialSymbols.Rounded.KeyboardArrowRight,
                            contentDescription = stringResource(MR.strings.neiro_download_review_next),
                        )
                    }
                }
            }
            CopyCard(
                label = review.oldSourceName,
                copy = sides?.incoming,
                preview = incoming,
                group = ChapterUploads.groupsOf(row.old).firstOrNull(),
                compareTo = null,
                fate = incomingFate,
                loading = sides == null,
                // Keep both: the name it gets in Local
                newName = sides?.keepBothName?.takeIf { local && localChoice == LocalChoice.KEEP_BOTH },
            )
            Icon(
                imageVector = MaterialSymbols.Rounded.ArrowDownward,
                contentDescription = null,
                modifier = Modifier.align(Alignment.CenterHorizontally).padding(vertical = 4.dp),
            )
            CopyCard(
                label = if (local) stringResource(MR.strings.neiro_download_review_local) else review.targetSourceName,
                copy = sides?.existing,
                preview = existing,
                group = if (local) null else row.target?.let { ChapterUploads.groupsOf(it).firstOrNull() },
                compareTo = incoming.takeIf { !identical },
                fate = existingFate,
                loading = sides == null,
                identical = identical,
            )
            if (local) {
                val choices = localChoices()
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth().padding(top = 16.dp)) {
                    choices.forEachIndexed { i, (choice, label) ->
                        SegmentedButton(
                            selected = choice == localChoice,
                            onClick = { onChange(emptySet()) { it.setLocal(listOf(oldId), choice) } },
                            shape = SegmentedButtonDefaults.itemShape(i, choices.size),
                            colors = reviewSegmentColors(),
                        ) {
                            Text(label, maxLines = 1, softWrap = false)
                        }
                    }
                }
            } else {
                val labels = rowChoices(row.move.targetDownloaded, review.copy)
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth().padding(top = 16.dp)) {
                    labels.forEachIndexed { i, label ->
                        SegmentedButton(
                            selected = (i == 1) == row.onto,
                            onClick = { onChange(setOf(oldId)) { it.setMoving(review, setOf(oldId), i == 1) } },
                            shape = SegmentedButtonDefaults.itemShape(i, labels.size),
                            colors = reviewSegmentColors(),
                        ) {
                            Text(label, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
    }
}

/**
 * One copy: where it is ([label]), Open, its first pages, and group · pages · size · date, values that differ from
 * [compareTo] highlighted, or an Identical tag when [identical]. [fate]: where it goes (null: it stays, shown as a
 * check). [newName]: the name it gets where it goes.
 */
@Composable
private fun CopyCard(
    label: String,
    copy: ChapterCopy?,
    preview: ChapterPreview?,
    group: String?,
    compareTo: ChapterPreview?,
    fate: Destination?,
    loading: Boolean,
    identical: Boolean = false,
    newName: String? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val missing = stringResource(MR.strings.neiro_download_review_missing)
    val highlight = MaterialTheme.colorScheme.tertiary
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp)
            .then(
                if (fate == null) {
                    Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(16.dp))
                } else {
                    Modifier
                },
            ),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FateBadge(fate)
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(start = 12.dp),
                )
                if (identical) {
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.padding(start = 8.dp),
                    ) {
                        Text(
                            text = stringResource(MR.strings.neiro_download_review_identical),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
                if (copy != null) {
                    TextButton(
                        onClick = {
                            scope.launch {
                                val ids = copy.open()
                                if (ids != null) {
                                    context.startActivity(ReaderActivity.newIntent(context, ids.first, ids.second))
                                } else {
                                    context.toast(missing)
                                }
                            }
                        },
                    ) {
                        Icon(MaterialSymbols.Rounded.OpenInNew, contentDescription = null, Modifier.size(18.dp))
                        Text(
                            text = stringResource(MR.strings.neiro_download_review_open),
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(vertical = 8.dp),
            ) {
                repeat(ChapterPreview.THUMBS) { i ->
                    val thumb = preview?.thumbs?.getOrNull(i)
                    val thumbModifier = Modifier
                        .weight(1f)
                        .aspectRatio(0.7f)
                        .clip(RoundedCornerShape(4.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                    if (thumb != null) {
                        Image(
                            bitmap = thumb,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = thumbModifier,
                        )
                    } else {
                        Box(thumbModifier)
                    }
                }
            }
            val text = when {
                loading || (copy != null && preview == null) -> buildAnnotatedString { append("…") }
                copy == null || preview == null -> buildAnnotatedString {
                    append(stringResource(MR.strings.neiro_download_review_missing))
                }
                else -> {
                    val pages = stringResource(MR.strings.neiro_download_review_pages, preview.pages)
                    val size = Formatter.formatShortFileSize(context, preview.size)
                    val date = DateUtils.formatDateTime(
                        context,
                        preview.modified,
                        DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_ALL,
                    )
                    val parts = listOfNotNull(
                        group?.let { it to false },
                        pages to (compareTo != null && compareTo.pages != preview.pages),
                        // Only what reads differently: two sizes that round to the same text aren't marked
                        size to (compareTo != null && Formatter.formatShortFileSize(context, compareTo.size) != size),
                        date to false,
                    )
                    buildAnnotatedString {
                        parts.forEachIndexed { i, (part, differs) ->
                            if (i > 0) append(" · ")
                            if (differs) withStyle(SpanStyle(color = highlight)) { append(part) } else append(part)
                        }
                    }
                }
            }
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (newName != null) {
                Text(
                    text = "→ $newName",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.tertiary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** A check on primary when the copy ends up where it is going; otherwise where it goes. */
@Composable
private fun FateBadge(fate: Destination?) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(
                if (fate == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
            ),
    ) {
        Icon(
            imageVector = if (fate == null) MaterialSymbols.Rounded.Check else destinationIcon(fate),
            contentDescription = null,
            tint = if (fate == null) {
                MaterialTheme.colorScheme.onPrimary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.size(18.dp),
        )
    }
}

/** What a chapter file holds: its pages counted the way the reader orders them, and the first few, small. */
internal class ChapterPreview(val pages: Int, val size: Long, val modified: Long, val thumbs: List<ImageBitmap>) {
    companion object {
        const val THUMBS = 4
        private const val THUMB_HEIGHT = 240

        fun load(context: Context, file: UniFile): ChapterPreview? = try {
            if (file.isDirectory) {
                val images = file.listFiles().orEmpty()
                    .filter { it.isFile && ImageUtil.isImage(it.name) }
                    .sortedWith { a, b -> a.name.orEmpty().compareToCaseInsensitiveNaturalOrder(b.name.orEmpty()) }
                ChapterPreview(
                    pages = images.size,
                    size = images.sumOf { it.length() },
                    modified = file.lastModified(),
                    thumbs = images.take(THUMBS).mapNotNull { image -> image.openInputStream().use(::decode) },
                )
            } else if (file.extension.equals("cbz", ignoreCase = true)) {
                file.archiveReader(context).use { reader ->
                    val names = reader.useEntries { entries ->
                        entries.filter { it.isFile && ImageUtil.isImage(it.name) }.map { it.name }.toList()
                    }.sortedWith { a, b -> a.compareToCaseInsensitiveNaturalOrder(b) }
                    ChapterPreview(
                        pages = names.size,
                        size = file.length(),
                        modified = file.lastModified(),
                        thumbs = names.take(THUMBS).mapNotNull { name -> reader.getInputStream(name)?.use(::decode) },
                    )
                }
            } else {
                null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Couldn't preview ${file.name}" }
            null
        }

        private fun decode(stream: InputStream): ImageBitmap? {
            val bytes = stream.readBytes()
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outHeight <= 0) return null
            var sample = 1
            while (bounds.outHeight / (sample * 2) >= THUMB_HEIGHT) sample *= 2
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
        }
    }
}

/**
 * One line per group among the old downloads, each mapped to a group of the new entry or left as it is. In a bulk run
 * the names hold for the rest of the run.
 */
@Composable
internal fun GroupNamesDialog(
    review: DownloadReview,
    mapping: Map<String, String>,
    onChange: (Map<String, String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val noGroup = stringResource(MR.strings.neiro_download_review_no_group)
    val oldGroups = remember(review) { groupNames(review.oldChapters) }
    val targetGroups = remember(review) { groupNames(review.targets) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(stringResource(MR.strings.neiro_download_review_group_names))
                if (review.inRun) {
                    Text(
                        text = stringResource(MR.strings.neiro_download_review_for_run),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        text = {
            val none = (oldGroups.keys + targetGroups.keys).all { it == DownloadMatcher.NO_GROUP }
            if (none) {
                Text(stringResource(MR.strings.neiro_download_review_no_groups))
            } else {
                GroupRows(oldGroups, targetGroups, mapping, noGroup, onChange)
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(MR.strings.action_ok)) }
        },
    )
}

@Composable
private fun GroupRows(
    oldGroups: Map<String, String?>,
    targetGroups: Map<String, String?>,
    mapping: Map<String, String>,
    noGroup: String,
    onChange: (Map<String, String>) -> Unit,
) {
    LazyColumn {
        items(oldGroups.entries.toList(), key = { it.key }) { (key, name) ->
            var expanded by remember { mutableStateOf(false) }
            val mapped = mapping[key]
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = name ?: noGroup,
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(text = "→", modifier = Modifier.padding(horizontal = 8.dp))
                Box(modifier = Modifier.weight(1f)) {
                    TextButton(onClick = { expanded = true }) {
                        Text(
                            text = when {
                                mapped == null -> stringResource(MR.strings.neiro_download_review_same_name)
                                // A mapping carried over from an earlier entry may name a group this one lacks
                                mapped == DownloadMatcher.NO_GROUP -> noGroup
                                else -> targetGroups[mapped] ?: mapped
                            },
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(MR.strings.neiro_download_review_same_name)) },
                            onClick = {
                                expanded = false
                                onChange(mapping - key)
                            },
                        )
                        targetGroups.forEach { (targetKey, targetName) ->
                            DropdownMenuItem(
                                text = { Text(targetName ?: noGroup) },
                                onClick = {
                                    expanded = false
                                    onChange(mapping + (key to targetKey))
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Normalised group key to the name as first seen (null for no group), in first-seen order. */
private fun groupNames(chapters: List<Chapter>): Map<String, String?> {
    val names = LinkedHashMap<String, String?>()
    chapters.forEach { chapter ->
        names.putIfAbsent(DownloadMatcher.groupKey(chapter), ChapterUploads.groupsOf(chapter).firstOrNull())
    }
    return names
}

/**
 * Asks which of the new entry's groups the downloads of [group] are, [current] (the mapping now) or else the best guess
 * selected; each choice shows how many of them it has uploads of. [onMatch] takes the chosen group's key.
 */
@Composable
internal fun GroupPromptDialog(
    review: DownloadReview,
    group: GroupPrompt,
    current: String?,
    onMatch: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val noGroup = stringResource(MR.strings.neiro_download_review_no_group)
    var selected by rememberSaveable(group.key) {
        mutableStateOf(
            current?.takeIf { key ->
                group.candidates.any { it.key == key }
            } ?: group.candidates.first().key,
        )
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(stringResource(MR.strings.neiro_download_review_which_group))
                Text(
                    text = "${group.name ?: "${review.oldSourceName} · $noGroup"} · " +
                        pluralStringResource(MR.plurals.neiro_download_review_downloads, group.count, group.count),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        text = {
            LazyColumn {
                items(group.candidates, key = { it.key }) { candidate ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selected = candidate.key },
                    ) {
                        RadioButton(selected = selected == candidate.key, onClick = null)
                        Text(
                            text = candidate.name ?: noGroup,
                            modifier = Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 12.dp),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = stringResource(
                                MR.strings.neiro_download_review_covered,
                                candidate.covered,
                                group.count,
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onMatch(selected) }) { Text(stringResource(MR.strings.neiro_download_review_match)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(MR.strings.neiro_download_review_not_now)) }
        },
    )
}
