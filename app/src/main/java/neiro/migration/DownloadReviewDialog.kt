package neiro.migration

import android.app.Application
import android.os.Build
import android.text.format.Formatter
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import mihon.core.metro.metroGraph
import neiro.uploads.ChapterUploads
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/** Shows the pending download review, if any, over whatever screen is open. */
@Composable
internal fun DownloadReviewHost() {
    val requests = remember { Injekt.get<Application>().metroGraph<NeiroMigrationGraph>().downloadReviewRequests }
    val pending by requests.pending.collectAsStateWithLifecycle()
    pending?.let { request -> key(request) { DownloadReviewDialog(request) } }
}

@Composable
private fun DownloadReviewDialog(request: DownloadReviewRequests.Pending) {
    val review = request.review
    val state by request.state.collectAsStateWithLifecycle()
    val rows = state.rows
    val options = state.options
    var picking by rememberSaveable { mutableStateOf<Int?>(null) }
    var editingGroups by rememberSaveable { mutableStateOf(false) }

    // Back cancels: a bulk run stops, a single migration is called off; nothing has changed yet either way
    val back = if (review.inRun) ReviewResult.Stop else ReviewResult.Cancel
    val sizes by produceState<Map<Long, Long>?>(null, review) { value = review.sizes?.invoke() }
    Dialog(
        onDismissRequest = { request.answer(back) },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        // The whole screen, behind the status and navigation bars and the cutout, in the surface colour; the content
        // keeps clear of them
        val view = LocalView.current
        val window = (view.parent as? DialogWindowProvider)?.window
        val lightBars = MaterialTheme.colorScheme.surface.luminance() > 0.5f
        DisposableEffect(window, lightBars) {
            if (window != null) coverSystemBars(window, view, lightBars)
            onDispose {}
        }
        Surface(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                // The header scrolls with the rows, so they stay visible in landscape
                LazyColumn(modifier = Modifier.weight(1f)) {
                    item(key = "header") {
                        ReviewHeader(review, options, request, onEditGroups = { editingGroups = true })
                    }
                    item(key = "select") {
                        Column {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 8.dp),
                            ) {
                                FlowRow(modifier = Modifier.weight(1f)) {
                                    TextButton(
                                        onClick = { request.update { s -> s.selectWhere { !it.targetDownloaded } } },
                                    ) {
                                        Text(stringResource(MR.strings.neiro_download_review_select_all))
                                    }
                                    TextButton(
                                        onClick = {
                                            request.update { s ->
                                                s.selectWhere { it.sameGroup && !it.targetDownloaded }
                                            }
                                        },
                                    ) {
                                        Text(stringResource(MR.strings.neiro_download_review_select_same))
                                    }
                                    TextButton(onClick = { request.update { s -> s.selectWhere { false } } }) {
                                        Text(stringResource(MR.strings.neiro_download_review_select_none))
                                    }
                                }
                                Text(
                                    text = stringResource(
                                        MR.strings.neiro_download_review_selected,
                                        rows.count { it.checked },
                                        rows.size,
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(end = 8.dp),
                                )
                            }
                            HorizontalDivider()
                        }
                    }
                    itemsIndexed(rows, key = { _, row -> row.old.id }) { index, row ->
                        ReviewRow(
                            row = row,
                            onCheckedChange = { checked -> request.update { it.setChecked(index, checked) } },
                            onClick = { picking = index },
                        )
                    }
                }
                HorizontalDivider()
                // A copy replacing one already there needs the full size until the old one goes
                val copySize = sizes?.let { known -> rows.filter { it.checked }.sumOf { known[it.old.id] ?: 0L } }
                if (copySize != null) {
                    val context = LocalContext.current
                    Text(
                        text = stringResource(
                            MR.strings.neiro_download_review_copy_size,
                            Formatter.formatShortFileSize(context, copySize),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    if (review.inRun) {
                        TextButton(onClick = { request.answer(ReviewResult.Stop) }) {
                            Text(stringResource(MR.strings.neiro_download_review_stop))
                        }
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    TextButton(onClick = { request.answer(ReviewResult.Skip) }) {
                        Text(
                            stringResource(
                                if (review.copy) {
                                    MR.strings.neiro_download_review_skip_copy
                                } else {
                                    MR.strings.neiro_download_review_skip
                                },
                            ),
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(onClick = { request.answer(ReviewResult.Confirm(rows, options)) }) {
                        Text(stringResource(MR.strings.neiro_download_review_confirm))
                    }
                }
            }
        }

        picking?.let { index ->
            TargetPicker(
                targets = review.targets,
                downloaded = review.targetDownloaded,
                row = rows[index],
                takenBy = rows.filterIndexed { i, row -> i != index && row.checked }
                    .mapNotNull { row -> row.target?.let { it.id to row.old.name } }
                    .toMap(),
                onDismiss = { picking = null },
                onPick = { target ->
                    picking = null
                    request.update { it.pick(review, index, target) }
                },
            )
        }
        if (editingGroups) {
            GroupMappingDialog(
                review = review,
                mapping = options.groupMapping,
                onChange = { mapping -> request.update { it.replan(review, it.options.copy(groupMapping = mapping)) } },
                onDismiss = { editingGroups = false },
            )
        }
    }
}

@Composable
private fun ReviewHeader(
    review: DownloadReview,
    options: MatchOptions,
    request: DownloadReviewRequests.Pending,
    onEditGroups: () -> Unit,
) {
    // Landscape leaves little height: one-line title, the group controls on one row
    val compact = LocalConfiguration.current.screenHeightDp < COMPACT_HEIGHT_DP
    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = if (compact) 8.dp else 12.dp)) {
        Text(
            text = stringResource(MR.strings.neiro_download_review_title, review.targetTitle),
            style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
            maxLines = if (compact) 1 else 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = "${review.oldSourceName} → ${review.targetSourceName}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = stringResource(
                if (review.copy) {
                    MR.strings.neiro_download_review_explainer_copy
                } else {
                    MR.strings.neiro_download_review_explainer
                },
            ),
            style = if (compact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(top = if (compact) 4.dp else 8.dp),
        )
        // Copied downloads stay with the old entry either way
        if (!review.copy) {
            Text(
                text = stringResource(
                    MR.strings.neiro_download_review_leftovers,
                    stringResource(leftoversLabel(review.leftovers)),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    request.update {
                        it.replan(review, it.options.copy(allowAnyGroup = !it.options.allowAnyGroup))
                    }
                }
                .padding(top = if (compact) 4.dp else 8.dp),
        ) {
            Text(
                text = stringResource(MR.strings.neiro_migration_downloads_any_group),
                modifier = Modifier.weight(1f),
            )
            Switch(
                checked = options.allowAnyGroup,
                onCheckedChange = { checked ->
                    request.update { it.replan(review, it.options.copy(allowAnyGroup = checked)) }
                },
            )
            if (compact) {
                TextButton(onClick = onEditGroups, modifier = Modifier.padding(start = 8.dp)) {
                    Text(stringResource(MR.strings.neiro_download_review_group_names))
                }
            }
        }
        if (!compact) {
            TextButton(onClick = onEditGroups) {
                Text(stringResource(MR.strings.neiro_download_review_group_names))
            }
        }
        if (review.inRun) {
            Text(
                text = stringResource(MR.strings.neiro_download_review_for_run),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private const val COMPACT_HEIGHT_DP = 480

private fun leftoversLabel(action: OldDownloadsAction) = when (action) {
    OldDownloadsAction.KEEP -> MR.strings.neiro_migration_old_downloads_keep
    OldDownloadsAction.DELETE -> MR.strings.neiro_migration_old_downloads_delete
    OldDownloadsAction.MOVE_TO_LOCAL -> MR.strings.neiro_migration_old_downloads_local
}

@Composable
private fun groupLabel(chapter: Chapter): String =
    ChapterUploads.groupsOf(chapter).firstOrNull() ?: stringResource(MR.strings.neiro_download_review_no_group)

@Composable
private fun ReviewRow(row: DownloadMove, onCheckedChange: (Boolean) -> Unit, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Checkbox(
            checked = row.checked,
            onCheckedChange = onCheckedChange,
            enabled = row.target != null,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "${row.old.name} · ${groupLabel(row.old)}",
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val target = row.target
            if (target != null) {
                Text(
                    text = "→ ${target.name} · ${groupLabel(target)}",
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val (status, color) = when (row.status) {
                MoveStatus.MATCHED ->
                    MR.strings.neiro_download_review_status_matched to
                        MaterialTheme.colorScheme.primary
                MoveStatus.AMBIGUOUS ->
                    MR.strings.neiro_download_review_status_ambiguous to
                        MaterialTheme.colorScheme.tertiary
                MoveStatus.OTHER_GROUP ->
                    MR.strings.neiro_download_review_status_other to
                        MaterialTheme.colorScheme.tertiary
                MoveStatus.TARGET_DOWNLOADED -> if (row.checked) {
                    MR.strings.neiro_download_review_status_replaces to MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MR.strings.neiro_download_review_status_downloaded to MaterialTheme.colorScheme.error
                }
                MoveStatus.NO_MATCH ->
                    MR.strings.neiro_download_review_status_none to
                        MaterialTheme.colorScheme.onSurfaceVariant
            }
            Text(text = stringResource(status), style = MaterialTheme.typography.labelMedium, color = color)
        }
    }
}

/**
 * The new entry's chapters to pick from, opened at the first chapter with [row]'s number (or its target, when that
 * comes first or no chapter has the number). [takenBy]: target chapter id to the name of the old chapter another
 * ticked row moves there; those are dimmed and say so.
 */
@Composable
private fun TargetPicker(
    targets: List<Chapter>,
    downloaded: Set<Long>,
    row: DownloadMove,
    takenBy: Map<Long, String>,
    onDismiss: () -> Unit,
    onPick: (Chapter) -> Unit,
) {
    val current = row.target
    val start = remember(row) {
        val target = targets.indexOfFirst { it.id == current?.id }.takeIf { it >= 0 }
        val sameNumber = targets
            .indexOfFirst { row.old.isRecognizedNumber && it.chapterNumber == row.old.chapterNumber }
            .takeIf { it >= 0 }
        listOfNotNull(target, sameNumber).minOrNull() ?: 0
    }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = start)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(MR.strings.neiro_download_review_pick)) },
        text = {
            LazyColumn(state = listState) {
                itemsIndexed(targets, key = { _, chapter -> chapter.id }) { _, chapter ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onPick(chapter) }
                            .padding(vertical = 8.dp),
                    ) {
                        val taken = takenBy[chapter.id]
                        Text(
                            text = chapter.name,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (chapter.id == current?.id) FontWeight.Bold else null,
                            color = if (taken != null) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                        val notes = listOfNotNull(
                            groupLabel(chapter),
                            stringResource(MR.strings.neiro_download_review_downloaded)
                                .takeIf { chapter.id in downloaded },
                        )
                        Text(
                            text = notes.joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (taken != null) {
                            Text(
                                text = stringResource(MR.strings.neiro_download_review_taken, taken),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.tertiary,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(MR.strings.action_cancel)) }
        },
    )
}

/** One line per group among the old downloads, each mapped to a group of the new entry or left as it is. */
@Composable
private fun GroupMappingDialog(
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
        title = { Text(stringResource(MR.strings.neiro_download_review_group_names)) },
        text = {
            LazyColumn {
                itemsIndexed(oldGroups.entries.toList(), key = { _, entry -> entry.key }) { _, (key, name) ->
                    var expanded by remember { mutableStateOf(false) }
                    val mapped = mapping[key]
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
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
                                        mapped == null -> stringResource(MR.strings.neiro_download_review_group_as_is)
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
                                    text = { Text(stringResource(MR.strings.neiro_download_review_group_as_is)) },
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
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(MR.strings.action_ok)) }
        },
    )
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
 * Makes the dialog's [window] cover the whole screen, status and navigation bars and cutout included, with transparent
 * bars over the content and [lightBars] icons. A dialog window doesn't draw the bars' background unless asked, and the
 * system then paints the status bar black.
 */
private fun coverSystemBars(window: Window, view: View, lightBars: Boolean) {
    window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
    window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
    WindowCompat.setDecorFitsSystemWindows(window, false)
    // A floating window is kept clear of the system bars unless told otherwise
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        window.attributes = window.attributes.apply {
            fitInsetsTypes = 0
            fitInsetsSides = 0
        }
    } else {
        window.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN)
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }
    @Suppress("DEPRECATION")
    window.statusBarColor = android.graphics.Color.TRANSPARENT
    @Suppress("DEPRECATION")
    window.navigationBarColor = android.graphics.Color.TRANSPARENT
    WindowCompat.getInsetsController(window, view).apply {
        isAppearanceLightStatusBars = lightBars
        isAppearanceLightNavigationBars = lightBars
    }
}
