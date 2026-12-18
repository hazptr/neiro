package neiro.migration

import android.content.Context
import android.os.Build
import android.text.format.Formatter
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.icerock.moko.resources.StringResource
import kotlinx.coroutines.launch
import mihon.core.navigation.Navigator
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Archive
import mihon.icons.materialsymbols.rounded.Book
import mihon.icons.materialsymbols.rounded.Check
import mihon.icons.materialsymbols.rounded.Close
import mihon.icons.materialsymbols.rounded.Compare
import mihon.icons.materialsymbols.rounded.Delete
import mihon.icons.materialsymbols.rounded.Edit
import mihon.icons.materialsymbols.rounded.Folder
import mihon.icons.materialsymbols.rounded.Group
import mihon.icons.materialsymbols.rounded.KeyboardArrowDown
import mihon.icons.materialsymbols.rounded.KeyboardArrowUp
import mihon.icons.materialsymbols.rounded.Link
import mihon.icons.materialsymbols.rounded.SelectAll
import mihon.icons.materialsymbols.rounded.Stop
import neiro.uploads.ChapterUploads
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.core.common.i18n.pluralStringResource as contextPlural
import tachiyomi.core.common.i18n.stringResource as contextString

/**
 * Shows a migration's pending download review ([DownloadReviewRequests]) over whatever screen is open, and starts the
 * one recovery sweep after app start ([DownloadFiles.sweepOnce]). Composed by MainActivity. The name (from the old
 * conflicts screen) and the unused [navigator] stay so MainActivity's hook line doesn't change.
 */
@Composable
fun DownloadConflictsHost(@Suppress("UNUSED_PARAMETER") navigator: Navigator) {
    DownloadReviewHost()
    LaunchedEffect(Unit) { migrationGraph().downloadFiles.sweepOnce() }
}

@Composable
private fun DownloadReviewHost() {
    val requests = remember { migrationGraph().downloadReviewRequests }
    val pending by requests.pending.collectAsStateWithLifecycle()
    pending?.let { request ->
        key(request) { DownloadReviewDialog(request) }
    }
}

/**
 * A review is waiting for an answer. The bulk migration screen hides its progress dialog meanwhile, so the review is
 * the only dialog, also in a recreated activity (where the screens' dialogs would show above this host's).
 */
@Composable
fun reviewPending(): Boolean {
    val requests = remember { migrationGraph().downloadReviewRequests }
    val pending by requests.pending.collectAsStateWithLifecycle()
    return pending != null
}

/** A sheet open over the review. */
private sealed interface ReviewSheet {
    data class Pick(val oldId: Long) : ReviewSheet
    data class Compare(val oldId: Long, val local: Boolean) : ReviewSheet
    data object Groups : ReviewSheet
}

private val sectionOrder = listOf(
    ReviewSection.OTHER_GROUP,
    ReviewSection.UNSURE,
    ReviewSection.NO_MATCH,
    ReviewSection.DOWNLOADED,
)

private val idSetSaver = listSaver<Set<Long>, Long>(save = { it.toList() }, restore = { it.toSet() })

@Composable
private fun DownloadReviewDialog(request: DownloadReviewRequests.Pending) {
    val review = request.review
    val state by request.state.collectAsStateWithLifecycle()
    var sheet by remember { mutableStateOf<ReviewSheet?>(null) }
    // Groups whose downloads are asked about in turn, which of the new entry's groups they are: at first those no
    // upload of the same group matches, later any the user asks for
    var prompts by rememberSaveable(stateSaver = stringListSaver) {
        mutableStateOf(
            DownloadMatcher.unmatchedGroups(
                review.oldChapters,
                review.targets,
                review.options.groupMapping,
                review.oldSourceName,
            ).map { it.key },
        )
    }
    val prompt = remember(review, prompts) {
        prompts.firstOrNull()?.let {
            DownloadMatcher.groupChoice(it, review.oldChapters, review.targets, review.oldSourceName)
        }
    }
    var picked by rememberSaveable(stateSaver = idSetSaver) { mutableStateOf(emptySet<Long>()) }
    // A row whose file a move takes along is listed with that move, never selectable
    val held = remember(state, review) { state.held(review) }
    val selected = picked - held
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val undo = stringResource(MR.strings.neiro_action_undo)
    val context = LocalContext.current

    // Rows set on the row itself stay where they were listed (moving or skipped) until the list scrolls or anything
    // else changes, so the row doesn't jump from under the finger
    var pinned by remember { mutableStateOf(emptyMap<Long, Boolean>()) }

    /**
     * Applies [change]; rows whose outcome it changed besides [acted] are named in a snackbar that can undo it. Any
     * change dismisses the snackbar of the one before.
     */
    fun change(acted: Set<Long>, change: (ReviewState) -> ReviewState) {
        pinned = emptyMap()
        val before = request.state.value
        val after = change(before)
        request.update { after }
        snackbar.currentSnackbarData?.dismiss()
        val displaced = before.displaced(after, acted)
        if (displaced.isEmpty()) return
        scope.launch {
            val result = snackbar.showSnackbar(
                message = displacedMessage(context, displaced),
                actionLabel = undo,
                duration = SnackbarDuration.Long,
            )
            if (result == SnackbarResult.ActionPerformed && request.state.value == after) request.update { before }
        }
    }

    /** [change] from row [id]'s own choice: the row stays where it is listed for now. */
    fun changeRow(id: Long, change: (ReviewState) -> ReviewState) {
        val listedMoving = request.state.value.rows.firstOrNull { it.old.id == id }?.onto
        change(setOf(id), change)
        if (listedMoving != null) pinned = mapOf(id to listedMoving)
    }

    // Identical Local copies start at Keep Local; only worked out once the screen shows a Local clash
    val clashShown = remember(state, review) { state.localRows(review).isNotEmpty() }
    LaunchedEffect(clashShown) {
        // The state the snackbar's Undo would go back from is gone
        if (clashShown && request.applyLocalIdentical()) snackbar.currentSnackbarData?.dismiss()
    }

    // Back cancels: a bulk run stops, a single migration is called off; nothing has changed yet either way
    val back = if (review.inRun) ReviewResult.Stop else ReviewResult.Cancel
    val sizes by produceState<Map<Long, Long>?>(null, review) { value = review.sizes?.invoke() }
    Dialog(
        onDismissRequest = { if (selected.isNotEmpty()) picked = emptySet() else request.answer(back) },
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
        // Landscape: the actions go in the top bar and the card shrinks to a line, so several rows fit
        val configuration = LocalConfiguration.current
        val wide = configuration.screenWidthDp > configuration.screenHeightDp
        val actions: @Composable RowScope.() -> Unit = {
            ReviewActions(
                review = review,
                spread = !wide,
                onStop = { request.answer(ReviewResult.Stop) },
                onSkipAll = {
                    request.answer(ReviewResult.Confirm(state.skipAll(review), choiceShown = false))
                },
                onConfirm = { request.answer(ReviewResult.Confirm(state, state.choiceShown(review))) },
            )
        }
        Surface(modifier = Modifier.fillMaxSize()) {
            // Bands go edge to edge; their content keeps clear of the cutout and side bars
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical)),
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    if (selected.isEmpty()) {
                        ReviewTopBar(review, wide, onClose = {
                            request.answer(back)
                        }, actions = actions.takeIf { wide })
                    } else {
                        SelectionTopBar(
                            count = selected.size,
                            onClose = { picked = emptySet() },
                            onSelectAll = {
                                picked = state.rows.mapNotNullTo(HashSet()) { row -> row.old.id.takeIf { it !in held } }
                            },
                        )
                    }
                    ReviewList(
                        review = review,
                        state = state,
                        wide = wide,
                        selected = selected,
                        copySize = sizes?.let { known ->
                            state.rows.filter { it.onto }.sumOf { known[it.old.id] ?: 0L }
                        },
                        onToggleSelected = { id -> picked = if (id in selected) selected - id else selected + id },
                        onChange = ::change,
                        pinned = pinned,
                        onRowChange = ::changeRow,
                        onScrolled = { pinned = emptyMap() },
                        onSheet = { sheet = it },
                        onMatchGroups = { prompts = it },
                        modifier = Modifier.weight(1f),
                    )
                    if (selected.isEmpty()) {
                        if (!wide) {
                            HorizontalDivider()
                            Row(modifier = Modifier.contentWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                                actions()
                            }
                        }
                    } else {
                        HorizontalDivider()
                        val rows = state.rows.filter { it.old.id in selected }
                        SelectionBottomBar(
                            rows = rows,
                            copy = review.copy,
                            onSkip = {
                                change(selected) { it.setMoving(review, selected, false) }
                                picked = emptySet()
                            },
                            onMove = { ids ->
                                change(ids) { it.setMoving(review, ids, true) }
                                picked = emptySet()
                            },
                            onPick = {
                                sheet = ReviewSheet.Pick(rows.single().old.id)
                                picked = emptySet()
                            },
                        )
                    }
                }
                SnackbarHost(snackbar, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 64.dp))
            }
        }

        when (val open = sheet) {
            is ReviewSheet.Pick -> state.rows.firstOrNull { it.old.id == open.oldId }?.let { row ->
                TargetPicker(
                    review = review,
                    state = state,
                    row = row,
                    onDismiss = { sheet = null },
                    onPick = { target ->
                        sheet = null
                        change(setOf(row.old.id)) { it.pick(review, row.old.id, target) }
                    },
                )
            }
            is ReviewSheet.Compare -> CompareSheet(
                review = review,
                state = state,
                start = open.oldId to open.local,
                onChange = ::change,
                onDismiss = { sheet = null },
            )
            ReviewSheet.Groups -> GroupNamesDialog(
                review = review,
                mapping = state.options.groupMapping,
                onChange = { mapping ->
                    change(emptySet()) { it.replan(review, it.options.copy(groupMapping = mapping)) }
                },
                onDismiss = { sheet = null },
            )
            null -> if (prompts.isNotEmpty() && selected.isEmpty()) {
                if (prompt == null) {
                    LaunchedEffect(prompts) { prompts = prompts.drop(1) }
                } else {
                    GroupPromptDialog(
                        review = review,
                        group = prompt,
                        current = state.options.groupMapping[prompt.key],
                        onMatch = { key ->
                            prompts = prompts.drop(1)
                            change(emptySet()) {
                                it.replan(
                                    review,
                                    it.options.copy(
                                        groupMapping =
                                        it.options.groupMapping + (prompt.key to key),
                                    ),
                                )
                            }
                        },
                        onDismiss = { prompts = prompts.drop(1) },
                    )
                }
            }
        }
    }
}

private val stringListSaver = listSaver<List<String>, String>(save = { it }, restore = { it })

/**
 * The snackbar for rows a change altered: one row by name, where it goes now (what differs there: the chapter's name,
 * else its group); several by count.
 */
private fun displacedMessage(context: Context, rows: List<ReviewRow>): String {
    val row = rows.singleOrNull() ?: run {
        val plural = if (rows.none { it.onto }) {
            MR.plurals.neiro_download_review_skipped_count
        } else {
            MR.plurals.neiro_download_review_changed
        }
        return context.contextPlural(plural, rows.size, rows.size)
    }
    val target = row.target?.takeIf { row.onto }
    return if (target != null) {
        val group = ChapterUploads.groupsOf(target).firstOrNull()
            ?: context.contextString(MR.strings.neiro_download_review_no_group)
        val where = if (sameName(target, row.old)) group else target.name
        context.contextString(MR.strings.neiro_download_review_moves_to, row.old.name, where)
    } else {
        context.contextString(MR.strings.neiro_download_review_skipped, row.old.name)
    }
}

@Composable
private fun ReviewTopBar(
    review: DownloadReview,
    wide: Boolean,
    onClose: () -> Unit,
    actions: (@Composable RowScope.() -> Unit)?,
) {
    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .contentWidth()
                .heightIn(min = if (wide) 56.dp else 64.dp)
                .padding(end = if (actions != null) 12.dp else 16.dp),
        ) {
            IconButton(onClick = onClose, modifier = Modifier.padding(horizontal = 4.dp)) {
                Icon(MaterialSymbols.Rounded.Close, contentDescription = stringResource(MR.strings.action_close))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = review.title,
                    style = if (wide) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val sources = sourcesLine(review)
                Text(
                    text = review.position?.let { (index, size) ->
                        stringResource(MR.strings.neiro_download_review_position, index, size) + " · " + sources
                    } ?: sources,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (actions != null) {
                Row(verticalAlignment = Alignment.CenterVertically) { actions() }
            }
        }
        review.position?.let { (index, size) ->
            LinearProgressIndicator(
                progress = { index.toFloat() / size },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/**
 * "Old source → new source"; when both read the same (two entries of one source), the source once and both entries'
 * chapter counts, so same-titled entries can be told apart.
 */
@Composable
private fun sourcesLine(review: DownloadReview): String {
    val counts = review.chapterCounts ?: return "${review.oldSourceName} → ${review.targetSourceName}"
    val (old, new) = counts
    return review.oldSourceName + " · " + old + " → " + pluralStringResource(MR.plurals.manga_num_chapters, new, new)
}

@Composable
private fun SelectionTopBar(count: Int, onClose: () -> Unit, onSelectAll: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .contentWidth()
            .heightIn(min = 64.dp),
    ) {
        IconButton(onClick = onClose, modifier = Modifier.padding(horizontal = 4.dp)) {
            Icon(MaterialSymbols.Rounded.Close, contentDescription = stringResource(MR.strings.action_cancel))
        }
        Text(
            text = stringResource(MR.strings.neiro_download_review_selected, count),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onSelectAll, modifier = Modifier.padding(end = 4.dp)) {
            Icon(MaterialSymbols.Rounded.SelectAll, contentDescription = stringResource(MR.strings.action_select_all))
        }
    }
}

@Composable
private fun ReviewList(
    review: DownloadReview,
    state: ReviewState,
    wide: Boolean,
    selected: Set<Long>,
    copySize: Long?,
    onToggleSelected: (Long) -> Unit,
    onChange: (Set<Long>, (ReviewState) -> ReviewState) -> Unit,
    pinned: Map<Long, Boolean>,
    onRowChange: (Long, (ReviewState) -> ReviewState) -> Unit,
    onScrolled: () -> Unit,
    onSheet: (ReviewSheet) -> Unit,
    onMatchGroups: (List<String>) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Rows without a problem: moving ones fold into one row, skipped ones get their own section; a row set on itself
    // stays where it was listed ([pinned]) until the list scrolls. A row whose file a move takes along is listed right
    // after that move's row, wherever it is
    val shares = remember(state, review) { state.fileShares(review) }
    val listed = state.rows.filter { it.old.id !in shares.heldBy }
    val riders = remember(state, shares) {
        state.rows.filter { it.old.id in shares.heldBy }.groupBy { shares.heldBy.getValue(it.old.id).old.id }
    }
    val fine = listed.filter { it.section == ReviewSection.FINE }
    val moving = fine.filter { pinned[it.old.id] ?: it.onto }
    val skipped = fine.filter { !(pinned[it.old.id] ?: it.onto) }
    var movingExpanded by rememberSaveable { mutableStateOf(moving.size <= MOVING_EXPANDED_UP_TO) }
    val localClashes = remember(state, review) { state.localRows(review, shares).mapTo(HashSet()) { it.old.id } }
    val selectionMode = selected.isNotEmpty()
    val listState = rememberLazyListState()
    val scrolled by rememberUpdatedState(onScrolled)
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { if (it) scrolled() }
    }

    // Every row's choices as wide as the widest, so they line up in one column
    val segmentWidth = segmentWidth(
        state.rows.flatMapTo(HashSet()) { row ->
            rowChoiceIds(row.move.targetDownloaded, review.copy, noMatch = false) +
                rowChoiceIds(row.move.targetDownloaded, review.copy, noMatch = true)
        },
    )

    fun LazyListScope.showRows(rows: List<ReviewRow>) = rowItems(
        rows = rows.flatMap { listOf(it) + riders[it.old.id].orEmpty() },
        segmentWidth = segmentWidth,
        review = review,
        state = state,
        selected = selected,
        selectionMode = selectionMode,
        localClashes = localClashes,
        shares = shares,
        onToggleSelected = onToggleSelected,
        onChange = onChange,
        onRowChange = onRowChange,
        onSheet = onSheet,
    )

    val chips: @Composable () -> Unit = {
        GroupChips(
            options = state.options,
            onAnyGroup = { any ->
                onChange(emptySet()) { it.replan(review, it.options.copy(allowAnyGroup = any)) }
            },
            onGroupNames = { onSheet(ReviewSheet.Groups) },
        )
    }

    LazyColumn(state = listState, modifier = modifier) {
        // Landscape: one block with the chips, scrolling away with the rows
        item(key = "summary") {
            SummaryCard(review, state, shares, copySize, wide, onChange, chips.takeIf { wide })
        }
        if (!wide) {
            item(key = "chips") {
                Box(modifier = Modifier.contentWidth().padding(horizontal = 16.dp)) { chips() }
            }
        }
        sectionOrder.forEach { section ->
            val rows = listed.filter { it.section == section }
            if (rows.isEmpty()) return@forEach
            item(key = "header-$section") {
                // Without a match a row moves only once one is picked, one by one: All can only skip
                val noMatch = section == ReviewSection.NO_MATCH
                val choices = rowChoices(section == ReviewSection.DOWNLOADED, review.copy)
                SectionHeader(
                    label = stringResource(sectionLabel(section)),
                    // A picked row has a match now: it reads and counts as moving, listed where it was
                    count = if (noMatch) rows.count { !it.onto } else rows.size,
                    choices = (if (noMatch) choices.take(1) else choices).takeIf { rows.size >= 2 },
                    // Checked only when every row in the section agrees
                    selectedIndex = allIndex(rows),
                    segmentWidth = segmentWidth,
                    onSelect = { index ->
                        val ids = rows.mapTo(HashSet()) { it.old.id }
                        onChange(ids) { it.setSection(review, section, moving = index == 1) }
                    },
                    onMatchGroup = if (section == ReviewSection.OTHER_GROUP) {
                        { onMatchGroups(rows.map { DownloadMatcher.groupKey(it.old) }.distinct()) }
                    } else {
                        null
                    },
                )
            }
            showRows(rows)
        }
        if (skipped.isNotEmpty()) {
            item(key = "header-skipped") {
                SectionHeader(
                    label = stringResource(MR.strings.neiro_download_review_skipped_section),
                    // What is skipped now, also rows still listed here until the list moves
                    count = fine.count { !it.onto },
                    choices = rowChoices(false, review.copy).takeIf { skipped.size >= 2 },
                    selectedIndex = allIndex(skipped),
                    segmentWidth = segmentWidth,
                    onSelect = { index ->
                        val ids = skipped.mapTo(HashSet()) { it.old.id }
                        onChange(ids) { it.setRows(review, ids, moving = index == 1) }
                    },
                )
            }
            showRows(skipped)
        }
        if (moving.isNotEmpty()) {
            item(key = "moving") {
                MovingHeader(
                    copy = review.copy,
                    // What moves now, also rows still listed in Skipped until the list moves
                    count = fine.count { it.onto },
                    expanded = movingExpanded,
                    onToggle = {
                        // Rows set on themselves go where they belong first, so none hides in a folded group
                        onScrolled()
                        movingExpanded = !movingExpanded
                    },
                )
            }
            if (movingExpanded) showRows(moving)
        }
        item(key = "end") { Spacer(modifier = Modifier.height(8.dp)) }
    }
}

/** The All control's state for [rows]: 1 when all move, 0 when none does, -1 when they differ. */
private fun allIndex(rows: List<ReviewRow>) = when {
    rows.all { it.onto } -> 1
    rows.none { it.onto } -> 0
    else -> -1
}

private const val MOVING_EXPANDED_UP_TO = 5

private fun LazyListScope.rowItems(
    rows: List<ReviewRow>,
    segmentWidth: Dp,
    review: DownloadReview,
    state: ReviewState,
    selected: Set<Long>,
    selectionMode: Boolean,
    localClashes: Set<Long>,
    shares: FileShares,
    onToggleSelected: (Long) -> Unit,
    onChange: (Set<Long>, (ReviewState) -> ReviewState) -> Unit,
    onRowChange: (Long, (ReviewState) -> ReviewState) -> Unit,
    onSheet: (ReviewSheet) -> Unit,
) {
    items(rows, key = { it.old.id }) { row ->
        val id = row.old.id
        // Without a target the second choice picks one; a picked row reads like any moving row
        val unpicked = row.target == null || (row.section == ReviewSection.NO_MATCH && !row.onto)
        ReviewRowItem(
            row = row,
            labels = rowChoices(row.move.targetDownloaded, review.copy, noMatch = unpicked),
            destination = destinationOf(row, state, review, shares),
            heldBy = shares.heldBy[id],
            segmentWidth = segmentWidth,
            selected = id in selected,
            selectionMode = selectionMode,
            onClick = { onSheet(ReviewSheet.Pick(id)) },
            onToggleSelected = { onToggleSelected(id) },
            onChoice = { index ->
                val move = index == 1
                when {
                    move && unpicked -> onSheet(ReviewSheet.Pick(id))
                    else -> onRowChange(id) { it.setMoving(review, setOf(id), move) }
                }
            },
            onRepick = if (row.section == ReviewSection.NO_MATCH && row.onto) {
                { onSheet(ReviewSheet.Pick(id)) }
            } else {
                null
            },
            onCompare = if (row.move.targetDownloaded) {
                { onSheet(ReviewSheet.Compare(id, local = false)) }
            } else {
                null
            },
            local = if (id in localClashes) {
                LocalClash(
                    choice = state.localChoice(id),
                    onChoice = { choice -> onChange(emptySet()) { it.setLocal(listOf(id), choice) } },
                    onCompare = { onSheet(ReviewSheet.Compare(id, local = true)) },
                )
            } else {
                null
            },
        )
    }
}

@Composable
private fun SummaryCard(
    review: DownloadReview,
    state: ReviewState,
    shares: FileShares,
    copySize: Long?,
    wide: Boolean,
    onChange: (Set<Long>, (ReviewState) -> ReviewState) -> Unit,
    chips: (@Composable () -> Unit)?,
) {
    val context = LocalContext.current
    val ontoCount = state.ontoCount.toString()
    val ontoValue = if (copySize != null) {
        ontoCount + " · " + Formatter.formatShortFileSize(context, copySize)
    } else {
        ontoCount
    }
    // Downloads a move takes along or holds aren't the not-moved choice's
    val notMoved = state.notMovedShown(review, shares)
    val showNotMoved = !review.copy && notMoved > 0
    val kept = shares.kept.size
    // Downloads going to Local where Local keeps its own copy: already there when identical, else deleted
    val drops = state.localDrops(review, shares)
    val dropped = drops.total
    val counts = buildList {
        add(SummaryCount(MaterialSymbols.Rounded.Book, MR.strings.neiro_download_review_new_entry, ontoValue, true))
        // Each line says what happens: kept, deleted or sent to Local
        val choiceLine = showNotMoved && notMoved > dropped
        val keptInLine = choiceLine && state.notMoved == NotMovedAction.KEEP
        if (showNotMoved) {
            if (choiceLine) {
                add(
                    SummaryCount(
                        notMovedIcon(state.notMoved),
                        notMovedLabel(state.notMoved),
                        (notMoved - dropped + if (keptInLine) kept else 0).toString(),
                        false,
                    ),
                )
            }
            if (drops.identical > 0) {
                add(
                    SummaryCount(
                        destinationIcon(Destination.LOCAL),
                        MR.strings.neiro_download_review_already_local,
                        drops.identical.toString(),
                        false,
                    ),
                )
            }
            if (drops.deleted > 0) {
                add(
                    SummaryCount(
                        destinationIcon(Destination.DELETE),
                        MR.strings.neiro_download_review_delete,
                        drops.deleted.toString(),
                        false,
                    ),
                )
            }
        }
        if (kept > 0 && !keptInLine) {
            add(
                SummaryCount(
                    destinationIcon(Destination.OLD_ENTRY),
                    MR.strings.neiro_download_review_keep,
                    kept.toString(),
                    false,
                ),
            )
        }
    }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.contentWidth().padding(horizontal = 16.dp, vertical = if (wide) 4.dp else 8.dp),
    ) {
        if (wide) {
            // Landscape: counts, choice and chips flow on as few lines as fit
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
                counts.forEach { count ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 40.dp)) {
                        Icon(
                            imageVector = count.icon,
                            contentDescription = null,
                            tint = count.tint(),
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = stringResource(count.label) + " " + count.value,
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }
                if (showNotMoved) {
                    // Wide enough that each choice has room around its check and label
                    NotMovedChoice(review, state, onChange, modifier = Modifier.widthIn(min = 300.dp), compact = true)
                }
                if (chips != null) chips()
            }
        } else {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                counts.forEach { count ->
                    SummaryLine(count.icon, stringResource(count.label), count.value, count.tint())
                }
                if (showNotMoved) {
                    NotMovedChoice(
                        review,
                        state,
                        onChange,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    )
                }
            }
        }
    }
}

private class SummaryCount(val icon: ImageVector, val label: StringResource, val value: String, val primary: Boolean) {
    @Composable
    fun tint(): Color = if (primary) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
private fun NotMovedChoice(
    review: DownloadReview,
    state: ReviewState,
    onChange: (Set<Long>, (ReviewState) -> ReviewState) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    // A folder shared with the new entry holds its files too: nothing there is deleted
    val options = notMovedOptions().filter { !review.shared || it.first != NotMovedAction.DELETE }
    ChoiceSegments(
        labels = options.map { stringResource(it.second) },
        selectedIndex = options.indexOfFirst { it.first == state.notMoved },
        onSelect = { index -> onChange(emptySet()) { it.withNotMoved(options[index].first) } },
        modifier = modifier,
        compact = compact,
    )
}

@Composable
private fun SummaryLine(icon: ImageVector, label: String, value: String, tint: Color) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(24.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f).padding(start = 16.dp),
        )
        Text(text = value, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun GroupChips(
    options: MatchOptions,
    onAnyGroup: (Boolean) -> Unit,
    onGroupNames: () -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
            selected = options.allowAnyGroup,
            onClick = { onAnyGroup(!options.allowAnyGroup) },
            label = { Text(stringResource(MR.strings.neiro_migration_downloads_any_group), maxLines = 1) },
            leadingIcon = { Icon(MaterialSymbols.Rounded.Group, contentDescription = null, Modifier.size(18.dp)) },
        )
        val mapped = options.groupMapping.size
        AssistChip(
            onClick = onGroupNames,
            label = {
                Text(
                    text = if (mapped > 0) {
                        stringResource(MR.strings.neiro_download_review_group_names_count, mapped)
                    } else {
                        stringResource(MR.strings.neiro_download_review_group_names)
                    },
                    maxLines = 1,
                )
            },
            leadingIcon = { Icon(MaterialSymbols.Rounded.Link, contentDescription = null, Modifier.size(18.dp)) },
            colors = if (mapped > 0) {
                AssistChipDefaults.assistChipColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
            } else {
                AssistChipDefaults.assistChipColors()
            },
        )
    }
}

@Composable
private fun SectionHeader(
    label: String,
    count: Int,
    choices: List<String>?,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    segmentWidth: Dp,
    onMatchGroup: (() -> Unit)? = null,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        // The control ends where the rows' choices do, before their destination icon
        modifier = Modifier
            .contentWidth()
            .heightIn(min = 48.dp)
            .padding(start = 16.dp, end = 12.dp + DESTINATION_GAP + DESTINATION_SIZE, top = 8.dp),
    ) {
        // The count always shows; a long label gives way first
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f).padding(end = 8.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(start = 8.dp),
                maxLines = 1,
            )
            if (onMatchGroup != null) {
                IconButton(onClick = onMatchGroup) {
                    Icon(
                        imageVector = MaterialSymbols.Rounded.Link,
                        contentDescription = stringResource(MR.strings.neiro_download_review_which_group),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
        if (choices != null) {
            Text(
                text = stringResource(MR.strings.neiro_download_review_all),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(end = 8.dp),
            )
            ChoiceSegments(
                labels = choices,
                selectedIndex = selectedIndex,
                onSelect = onSelect,
                compact = true,
                segmentWidth = segmentWidth,
            )
            // One choice sits over the rows' first one
            if (choices.size == 1) Spacer(modifier = Modifier.width(segmentWidth))
        }
    }
}

/** A row's Local name clash: what Local keeps ([choice]), shown when the row's download goes to Local. */
private class LocalClash(val choice: LocalChoice, val onChoice: (LocalChoice) -> Unit, val onCompare: () -> Unit)

/**
 * One old download: its name (whole, on up to three lines), then its group (and "→ target" where that differs) with
 * compare and its choices beside it, or below it when the group needs the room; a third line when Local already has its
 * name. In selection mode a tap anywhere on the row selects it, the choices don't act.
 */
@Composable
private fun LazyItemScope.ReviewRowItem(
    row: ReviewRow,
    labels: List<String>,
    destination: Destination,
    heldBy: ReviewRow?,
    segmentWidth: Dp,
    selected: Boolean,
    selectionMode: Boolean,
    onClick: () -> Unit,
    onToggleSelected: () -> Unit,
    onChoice: (Int) -> Unit,
    onRepick: (() -> Unit)?,
    onCompare: (() -> Unit)?,
    local: LocalClash?,
) {
    // On the selection highlight, text takes the highlight's own content colour
    val colors = MaterialTheme.colorScheme
    val text = if (selected) colors.onSecondaryContainer else colors.onSurface
    val quiet = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant
    val group = groupLabel(row.old)
    Box(
        modifier = Modifier
            // A row that changes place slides there
            .animateItem()
            .fillMaxWidth()
            .background(
                if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
            ),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .then(
                    when {
                        // Goes along with the move listed above it: nothing to choose
                        heldBy != null -> Modifier
                        // One item, read and toggled by the overlay below
                        selectionMode -> Modifier.clearAndSetSemantics {}
                        else -> Modifier.combinedClickable(onClick = onClick, onLongClick = onToggleSelected)
                    },
                )
                .contentWidth()
                .padding(start = 16.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = row.old.name,
                    style = MaterialTheme.typography.bodyMedium,
                    color = text,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                val detail = @Composable {
                    Text(
                        text = detailLine(row, heldBy),
                        style = MaterialTheme.typography.bodySmall,
                        color = quiet,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (heldBy != null) {
                    Box(modifier = Modifier.padding(top = 2.dp)) { detail() }
                } else {
                    DetailAndControls(
                        detail = detail,
                        controls = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (onRepick != null) RepickButton(onRepick, quiet)
                                if (onCompare != null) CompareButton(onCompare, quiet)
                                ChoiceSegments(
                                    labels = labels,
                                    selectedIndex = if (row.onto) 1 else 0,
                                    onSelect = onChoice,
                                    compact = true,
                                    highlighted = selected,
                                    segmentWidth = segmentWidth,
                                    modifier = Modifier.padding(start = 4.dp),
                                )
                            }
                        },
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                if (local != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                        Text(
                            text = stringResource(MR.strings.neiro_download_review_in_local),
                            style = MaterialTheme.typography.bodySmall,
                            color = quiet,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        CompareButton(local.onCompare, quiet)
                        LocalChoiceMenu(
                            choice = local.choice,
                            onChoice = local.onChoice,
                            modifier = Modifier.padding(start = 4.dp),
                        )
                    }
                }
            }
            DestinationIcon(
                destination,
                modifier = Modifier.padding(start = DESTINATION_GAP),
                tint = if (selected) colors.onSecondaryContainer else null,
            )
        }
        if (selectionMode && heldBy == null) {
            // Above the choices, so a tap on them selects too
            Box(
                modifier = Modifier
                    .matchParentSize()
                    // Duplicate uploads share a name: the group tells them apart
                    .semantics { contentDescription = row.old.name + ", " + group }
                    .toggleable(value = selected, role = Role.Checkbox, onValueChange = { onToggleSelected() }),
            )
        }
    }
}

/**
 * [detail] and [controls] on one line when the detail fits beside them in full; otherwise the detail gets the whole
 * width and the controls go below it, at the end.
 */
@Composable
private fun DetailAndControls(
    detail: @Composable () -> Unit,
    controls: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    Layout(contents = listOf(detail, controls), modifier = modifier) { (detailParts, controlParts), constraints ->
        val width = constraints.maxWidth
        val gap = 8.dp.roundToPx()
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val controlsPlaced = controlParts.first().measure(loose)
        val detailPart = detailParts.first()
        val beside = width - controlsPlaced.width - gap
        if (beside > 0 && detailPart.maxIntrinsicWidth(Constraints.Infinity) <= beside) {
            val detailPlaced = detailPart.measure(loose.copy(maxWidth = beside))
            val height = maxOf(detailPlaced.height, controlsPlaced.height)
            layout(width, height) {
                detailPlaced.place(0, (height - detailPlaced.height) / 2)
                controlsPlaced.place(width - controlsPlaced.width, (height - controlsPlaced.height) / 2)
            }
        } else {
            val detailPlaced = detailPart.measure(loose)
            layout(width, detailPlaced.height + controlsPlaced.height) {
                detailPlaced.place(0, 0)
                controlsPlaced.place(width - controlsPlaced.width, detailPlaced.height)
            }
        }
    }
}

@Composable
private fun CompareButton(onClick: () -> Unit, tint: Color) {
    IconButton(onClick = onClick, modifier = Modifier.size(32.dp)) {
        Icon(
            imageVector = MaterialSymbols.Rounded.Compare,
            contentDescription = stringResource(MR.strings.neiro_download_review_compare),
            tint = tint,
            modifier = Modifier.size(18.dp),
        )
    }
}

/** Opens the picker again for a row moving onto a chapter picked by hand. */
@Composable
private fun RepickButton(onClick: () -> Unit, tint: Color) {
    IconButton(onClick = onClick, modifier = Modifier.size(32.dp)) {
        Icon(
            imageVector = MaterialSymbols.Rounded.Edit,
            contentDescription = stringResource(MR.strings.neiro_download_review_pick),
            tint = tint,
            modifier = Modifier.size(18.dp),
        )
    }
}

/**
 * The second line: the old group, then, for a row that moves, "→ " and what differs on the new entry (another name or
 * group). A row whose file a move takes along ([heldBy]) shows where that move goes, by name.
 */
@Composable
private fun detailLine(row: ReviewRow, heldBy: ReviewRow?): String {
    val group = groupLabel(row.old)
    if (heldBy != null) {
        val target = heldBy.target ?: return group
        val targetGroup = groupLabel(target)
        return group + " → " + listOfNotNull(target.name, targetGroup.takeIf { it != group }).joinToString(" · ")
    }
    val target = row.target?.takeIf { row.onto } ?: return group
    val parts = listOfNotNull(
        target.name.takeIf { !sameName(it, row.old) },
        groupLabel(target).takeIf { !row.move.sameGroup },
    )
    return if (parts.isEmpty()) group else group + " → " + parts.joinToString(" · ")
}

private fun sameName(a: Chapter, b: Chapter) = sameName(a.name, b)

private fun sameName(name: String, b: Chapter) = name.trim().equals(b.name.trim(), ignoreCase = true)

/**
 * Content of the list and its bars: clear of the cutout and side bars, at most [MAX_CONTENT_WIDTH] wide and centred,
 * so choices stay near the text they belong to on a wide window. A band's background goes before it, edge to edge.
 */
@Composable
private fun Modifier.contentWidth(): Modifier = fillMaxWidth()
    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
    .wrapContentWidth(Alignment.CenterHorizontally)
    .widthIn(max = MAX_CONTENT_WIDTH)
    .fillMaxWidth()

private val MAX_CONTENT_WIDTH: Dp = 720.dp

/**
 * Three choices don't fit a compact row: the current one, opening a menu of all three. As wide as the widest choice,
 * so every row's menu and compare button line up.
 */
@Composable
private fun LocalChoiceMenu(choice: LocalChoice, onChoice: (LocalChoice) -> Unit, modifier: Modifier = Modifier) {
    var expanded by remember { mutableStateOf(false) }
    val choices = localChoices()
    val width = localMenuWidth()
    Box(modifier = modifier) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(RoundedCornerShape(16.dp))
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(16.dp))
                .clickable { expanded = true }
                .height(32.dp)
                .width(width)
                .padding(start = 12.dp, end = 4.dp),
        ) {
            Text(
                text = choices.first { it.first == choice }.second,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.weight(1f),
            )
            Icon(MaterialSymbols.Rounded.KeyboardArrowDown, contentDescription = null, Modifier.size(20.dp))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            choices.forEach { (value, label) ->
                DropdownMenuItem(
                    text = { Text(label) },
                    onClick = {
                        expanded = false
                        onChoice(value)
                    },
                    trailingIcon = if (value == choice) {
                        { Icon(MaterialSymbols.Rounded.Check, contentDescription = null) }
                    } else {
                        null
                    },
                    modifier = Modifier.semantics { selected = value == choice },
                )
            }
        }
    }
}

@Composable
private fun MovingHeader(copy: Boolean, count: Int, expanded: Boolean, onToggle: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .padding(top = 8.dp)
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onToggle)
            .contentWidth()
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp),
    ) {
        Icon(
            imageVector = MaterialSymbols.Rounded.Book,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = stringResource(
                if (copy) MR.strings.neiro_download_review_copying else MR.strings.neiro_download_review_moving,
            ),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(start = 16.dp),
        )
        Text(
            text = count.toString(),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(start = 8.dp).weight(1f),
        )
        Icon(
            imageVector = if (expanded) {
                MaterialSymbols.Rounded.KeyboardArrowUp
            } else {
                MaterialSymbols.Rounded.KeyboardArrowDown
            },
            contentDescription = stringResource(
                if (expanded) MR.strings.neiro_download_review_collapse else MR.strings.neiro_download_review_expand,
            ),
        )
    }
}

/** Stop (in a bulk run), Skip all and Migrate (Copy), at the bottom, or in the top bar in landscape. */
@Composable
private fun RowScope.ReviewActions(
    review: DownloadReview,
    spread: Boolean,
    onStop: () -> Unit,
    onSkipAll: () -> Unit,
    onConfirm: () -> Unit,
) {
    if (review.inRun) {
        TextButton(onClick = onStop) {
            Icon(MaterialSymbols.Rounded.Stop, contentDescription = null, Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            OneLine(stringResource(MR.strings.neiro_download_review_stop))
        }
    }
    // At the bottom: Stop on the left, the rest on the right
    Spacer(modifier = if (spread) Modifier.weight(1f) else Modifier.width(8.dp))
    TextButton(onClick = onSkipAll) {
        OneLine(stringResource(MR.strings.neiro_download_review_skip_all))
    }
    Spacer(modifier = Modifier.width(8.dp))
    Button(onClick = onConfirm) {
        OneLine(stringResource(if (review.copy) MR.strings.copy else MR.strings.migrate))
    }
}

@Composable
private fun SelectionBottomBar(
    rows: List<ReviewRow>,
    copy: Boolean,
    onSkip: () -> Unit,
    onMove: (Set<Long>) -> Unit,
    onPick: () -> Unit,
) {
    // Replacing is only offered on its own, for rows that all have a copy there
    val replaceAll = rows.isNotEmpty() && rows.all { it.target != null && it.move.targetDownloaded }
    val movable = rows.filter { it.target != null && (replaceAll || !it.move.targetDownloaded) }
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        modifier = Modifier.contentWidth().padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        FilledTonalButton(onClick = onSkip) { OneLine(stringResource(MR.strings.neiro_download_review_skip)) }
        FilledTonalButton(
            onClick = { onMove(movable.mapTo(HashSet()) { it.old.id }) },
            enabled = movable.isNotEmpty(),
        ) {
            OneLine(stringResource(rowChoiceIds(replaceAll, copy)[1]))
        }
        if (rows.size == 1) {
            FilledTonalButton(onClick = onPick) { OneLine(stringResource(MR.strings.neiro_download_review_pick)) }
        }
    }
}

/**
 * Material 3 segmented buttons: [labels] side by side, [selectedIndex] filled with a check (-1: none, as for a
 * section whose rows differ). [compact]: the small version for a row or section header.
 */
@Composable
internal fun ChoiceSegments(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    highlighted: Boolean = false,
    segmentWidth: Dp = Dp.Unspecified,
) {
    SingleChoiceSegmentedButtonRow(modifier = if (compact) modifier.height(COMPACT_HEIGHT) else modifier) {
        labels.forEachIndexed { index, label ->
            val active = index == selectedIndex
            SegmentedButton(
                selected = active,
                onClick = { onSelect(index) },
                shape = SegmentedButtonDefaults.itemShape(index, labels.size),
                colors = reviewSegmentColors(highlighted),
                contentPadding = if (compact) {
                    PaddingValues(horizontal = 10.dp)
                } else {
                    SegmentedButtonDefaults.ContentPadding
                },
                modifier = (if (compact) Modifier.height(COMPACT_HEIGHT) else Modifier).widthIn(min = segmentWidth),
            ) {
                Text(
                    text = label,
                    style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
                    fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

private val COMPACT_HEIGHT = 32.dp

/**
 * The width a compact segment needs for the widest of [labels] (string ids), selected: check, label and padding; every
 * row's choices take it, so they line up.
 */
@Composable
private fun segmentWidth(labels: Set<StringResource>): Dp {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium)
    val texts = labels.map { stringResource(it) }
    val density = LocalDensity.current
    return remember(texts, style, density) {
        val widest = texts.maxOfOrNull { measurer.measure(it, style, maxLines = 1, softWrap = false).size.width } ?: 0
        // Padding (10 dp each side), the check (18 dp) and its gap (8 dp), and the border
        with(density) { widest.toDp() } + 20.dp + 18.dp + 8.dp + 2.dp
    }
}

/** The width [LocalChoiceMenu] needs for its widest choice: padding, label, arrow and border. */
@Composable
private fun localMenuWidth(): Dp {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelLarge
    val texts = localChoices().map { it.second }
    val density = LocalDensity.current
    return remember(texts, style, density) {
        val widest = texts.maxOfOrNull { measurer.measure(it, style, maxLines = 1, softWrap = false).size.width } ?: 0
        with(density) { widest.toDp() } + 12.dp + 4.dp + 20.dp + 2.dp
    }
}

/**
 * Selected: the secondary container with a check (on a [highlighted] row, which has that colour itself: primary);
 * not selected: no fill, quieter text (on a highlighted row, the highlight's content colour).
 */
@Composable
internal fun reviewSegmentColors(highlighted: Boolean = false) = SegmentedButtonDefaults.colors(
    activeContainerColor = if (highlighted) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.secondaryContainer
    },
    activeContentColor = if (highlighted) {
        MaterialTheme.colorScheme.onPrimary
    } else {
        MaterialTheme.colorScheme.onSecondaryContainer
    },
    inactiveContainerColor = Color.Transparent,
    inactiveContentColor = if (highlighted) {
        MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    },
)

/** Where a download ends up. */
internal enum class Destination { NEW_ENTRY, LOCAL, OLD_ENTRY, DELETE }

/**
 * Where [row] ends up ([shares]: [ReviewState.fileShares]): a row whose file a move takes goes with it, one whose files
 * an earlier row takes goes as that one does.
 */
internal fun destinationOf(
    row: ReviewRow,
    state: ReviewState,
    review: DownloadReview,
    shares: FileShares,
): Destination = when {
    row.onto || row.old.id in shares.heldBy -> Destination.NEW_ENTRY
    review.copy || row.old.id in shares.kept -> Destination.OLD_ENTRY
    else -> when (state.notMoved) {
        NotMovedAction.KEEP -> Destination.OLD_ENTRY
        NotMovedAction.DELETE -> if (review.shared) Destination.OLD_ENTRY else Destination.DELETE
        NotMovedAction.TO_LOCAL -> {
            // Local keeps its own copy: identical ones are already there, else the incoming one is deleted
            val settledBy = shares.with[row.old.id] ?: row.old.id
            val dropped = settledBy in review.localClashes &&
                state.localChoice(settledBy) == LocalChoice.KEEP_LOCAL &&
                !state.inLocalByDefault(settledBy)
            if (dropped) Destination.DELETE else Destination.LOCAL
        }
    }
}

internal fun destinationIcon(destination: Destination): ImageVector = when (destination) {
    Destination.NEW_ENTRY -> MaterialSymbols.Rounded.Book
    Destination.LOCAL -> MaterialSymbols.Rounded.Folder
    Destination.OLD_ENTRY -> MaterialSymbols.Rounded.Archive
    Destination.DELETE -> MaterialSymbols.Rounded.Delete
}

private val DESTINATION_SIZE = 22.dp
private val DESTINATION_GAP = 12.dp

@Composable
internal fun DestinationIcon(destination: Destination, modifier: Modifier = Modifier, tint: Color? = null) {
    val description = when (destination) {
        Destination.NEW_ENTRY -> MR.strings.neiro_download_review_to_new_entry
        Destination.LOCAL -> MR.strings.neiro_download_review_to_local
        Destination.OLD_ENTRY -> MR.strings.neiro_download_review_stays
        Destination.DELETE -> MR.strings.neiro_download_review_delete
    }
    Icon(
        imageVector = destinationIcon(destination),
        contentDescription = stringResource(description),
        tint = tint ?: if (destination == Destination.NEW_ENTRY) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        modifier = modifier.size(DESTINATION_SIZE),
    )
}

private fun notMovedIcon(action: NotMovedAction) = destinationIcon(
    when (action) {
        NotMovedAction.KEEP -> Destination.OLD_ENTRY
        NotMovedAction.DELETE -> Destination.DELETE
        NotMovedAction.TO_LOCAL -> Destination.LOCAL
    },
)

private fun notMovedOptions() = listOf(
    NotMovedAction.KEEP to MR.strings.neiro_download_review_keep,
    NotMovedAction.DELETE to MR.strings.neiro_download_review_delete,
    NotMovedAction.TO_LOCAL to MR.strings.neiro_download_review_to_local,
)

private fun sectionLabel(section: ReviewSection) = when (section) {
    ReviewSection.OTHER_GROUP -> MR.strings.neiro_download_review_other_group
    ReviewSection.UNSURE -> MR.strings.neiro_download_review_unsure
    ReviewSection.NO_MATCH -> MR.strings.neiro_download_review_no_match
    ReviewSection.DOWNLOADED -> MR.strings.neiro_download_review_downloaded_there
    ReviewSection.FINE -> MR.strings.neiro_download_review_moving
}

/**
 * A row's two choices: not moved, onto the target; a target with its own copy reads Skip / Replace, a row
 * without a match ([noMatch]) Skip / Pick.
 */
internal fun rowChoiceIds(targetDownloaded: Boolean, copy: Boolean, noMatch: Boolean = false) = when {
    targetDownloaded -> listOf(MR.strings.neiro_download_review_skip, MR.strings.neiro_download_review_replace)
    noMatch -> listOf(MR.strings.neiro_download_review_skip, MR.strings.neiro_download_review_pick_short)
    else -> listOf(
        MR.strings.neiro_download_review_skip,
        if (copy) MR.strings.neiro_download_review_copy else MR.strings.neiro_download_review_move,
    )
}

@Composable
internal fun rowChoices(targetDownloaded: Boolean, copy: Boolean, noMatch: Boolean = false): List<String> =
    rowChoiceIds(targetDownloaded, copy, noMatch).map { stringResource(it) }

@Composable
internal fun localChoices(): List<Pair<LocalChoice, String>> = listOf(
    LocalChoice.KEEP_LOCAL to stringResource(MR.strings.neiro_download_review_keep_local),
    LocalChoice.KEEP_NEW to stringResource(MR.strings.neiro_download_review_keep_new),
    LocalChoice.KEEP_BOTH to stringResource(MR.strings.neiro_download_review_keep_both),
)

@Composable
internal fun groupLabel(chapter: Chapter): String =
    ChapterUploads.groupsOf(chapter).firstOrNull() ?: stringResource(MR.strings.neiro_download_review_no_group)

/** A button label that never wraps. */
@Composable
internal fun OneLine(text: String) {
    Text(text = text, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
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
