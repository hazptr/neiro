package neiro.explorer

import android.text.format.Formatter
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import dev.zacsweers.metrox.viewmodel.metroViewModel
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.AppBarActions
import eu.kanade.presentation.components.AppBarTitle
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import mihon.core.navigation.LocalNavigator
import mihon.core.navigation.MangaRoute
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.ArrowForward
import mihon.icons.materialsymbols.rounded.Autorenew
import mihon.icons.materialsymbols.rounded.Close
import mihon.icons.materialsymbols.rounded.Delete
import mihon.icons.materialsymbols.rounded.DriveFileMove
import mihon.icons.materialsymbols.rounded.Folder
import mihon.icons.materialsymbols.rounded.Link
import mihon.icons.materialsymbols.rounded.SelectAll
import neiro.downloads.FolderRef
import neiro.downloads.collisionKey
import neiro.library.HiddenSeries
import neiro.look.AlertDialog
import neiro.look.FilterChip
import neiro.look.dotted
import neiro.look.pickedRow
import neiro.match.MatchRequest
import neiro.match.matchGraph
import neiro.names.SeriesName
import neiro.selection.ActionGround
import tachiyomi.domain.manga.model.Manga
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.DISABLED_ALPHA
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.LoadingScreen

/** The downloads explorer's series list; [mangaId]: only that library series' folder. */
@Serializable
data class DownloadsExplorerRoute(val mangaId: Long? = null) : NavKey

/** The downloaded chapters of the series folder [series] in the source folder [source], of library series [mangaId]. */
@Serializable
data class ExplorerSeriesRoute(val source: String, val series: String, val mangaId: Long? = null) : NavKey

/**
 * Every series folder with downloads but those of series locked views hide, loaded again after each change of either,
 * sizes filled in once known.
 */
@Composable
private fun rememberExplorerSeries(explorer: DownloadsExplorer): State<Explored?> {
    val changes by explorer.changes.collectAsState()
    val hidden by remember { HiddenSeries.hidden }.collectAsState(initial = null)
    return produceState<Explored?>(null, changes, hidden) {
        val shownOnly = hidden ?: return@produceState
        val list = explorer.load(shownOnly)
        value = Explored.of(list)
        if (explorer.measureMissing(list)) value = Explored.of(explorer.load(shownOnly))
    }
}

/** The [series] folders, with the unclear files of [all] of them and [bySeries]. */
private class Explored(
    val series: List<ExplorerSeries>,
    private val all: UnclearFiles?,
    private val bySeries: Map<Long?, UnclearFiles>,
) {
    /** The unclear files of the series [only]; of all for null. */
    fun unclear(only: Long?): UnclearFiles? = if (only == null) all else bySeries[only]

    companion object {
        suspend fun of(series: List<ExplorerSeries>): Explored = withContext(Dispatchers.Default) {
            val files = ExplorerModel.unclear(series)
            Explored(
                series = series,
                all = files.takeIf { it.isNotEmpty() }?.let(::UnclearFiles),
                bySeries = files.groupBy { it.first.manga?.id }.mapValues { UnclearFiles(it.value) },
            )
        }
    }
}

/** What the row over the list says: "12 files · 2 series · 104 MB". */
@Composable
internal fun UnclearRow(unclear: UnclearFiles, isBusy: Boolean, onClick: () -> Unit) {
    val files = unclear.files.size
    ExplorerRow(
        title = stringResource(MR.strings.neiro_unclear),
        supporting = listOf(
            pluralStringResource(MR.plurals.neiro_unclear_files, files, files),
            pluralStringResource(MR.plurals.neiro_restore_series, unclear.series, unclear.series),
            size(unclear.bytes, unclear.isSizeKnown),
        ).dotted(),
        status = null,
        selected = false,
        modifier = Modifier.clickable(enabled = !isBusy, role = Role.Button, onClick = onClick),
        busy = isBusy,
    )
}

@Composable
private fun statusLabel(status: ExplorerStatus): String? = when (status) {
    ExplorerStatus.UNKNOWN_SOURCE -> stringResource(MR.strings.neiro_explorer_unknown_source)
    ExplorerStatus.SOURCE_REMOVED -> stringResource(MR.strings.neiro_explorer_source_removed)
    ExplorerStatus.NOT_IN_LIBRARY -> stringResource(MR.strings.neiro_explorer_not_in_library)
    ExplorerStatus.UNMATCHED -> stringResource(MR.strings.neiro_explorer_unmatched)
    ExplorerStatus.NOT_ON_SOURCE -> stringResource(MR.strings.neiro_not_on_source)
    ExplorerStatus.NONE -> null
}

@Composable
private fun size(bytes: Long, known: Boolean): String {
    val context = LocalContext.current
    return if (known) Formatter.formatShortFileSize(context, bytes) else "…"
}

/** A folder as the list and its saved selection name it. */
private val FolderRef.key: String get() = "$source/$series"

/** The series list: sort, status filters, selection and the verbs. */
@Composable
fun DownloadsExplorerScreen(route: DownloadsExplorerRoute) {
    val navigator = LocalNavigator.current
    val explorer = remember { explorerGraph().downloadsExplorer }
    val all by rememberExplorerSeries(explorer)
    var sort by rememberSaveable { mutableStateOf(ExplorerSort.SIZE) }
    var statuses by rememberSaveable { mutableStateOf(emptySet<ExplorerStatus>()) }
    var only by rememberSaveable { mutableStateOf(route.mangaId) }
    var selected by rememberSaveable { mutableStateOf(emptySet<String>()) }
    val deleting by explorer.deleting.collectAsState()
    val busy = deleting.mapTo(HashSet()) { it.ref.key }
    val list = all?.series
    val unclear = metroViewModel<UnclearViewModel>()
    val shown = list?.let { series ->
        ExplorerModel.sorted(
            ExplorerModel.filtered(series, ExplorerModel.activeStatuses(statuses, series))
                .filter { only == null || it.manga?.id == only },
            sort,
        )
    }
    val selections = shown.orEmpty().filter {
        it.ref.key in selected && it.ref.key !in busy
    }.map { ExplorerSelection(it) }
    // The filter chip keeps the series' name once its downloads have gone
    var onlyTitle by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(list, deleting) {
        // Not loaded yet: what a recreated screen had is kept
        if (list == null) return@LaunchedEffect
        val present = list.mapTo(HashSet()) { it.ref.key }
        selected = selected.filterTo(HashSet()) { it in present && it !in busy }
        statuses = ExplorerModel.activeStatuses(statuses, list)
        list.firstOrNull { only != null && it.manga?.id == only }?.let { onlyTitle = it.title }
    }
    val verbs = rememberVerbs(explorer) { selected = emptySet() }

    UnclearSheet(unclear)
    Scaffold(
        topBar = { scrollBehavior ->
            AppBar(
                titleContent = {
                    AppBarTitle(
                        if (selected.isEmpty()) {
                            stringResource(MR.strings.neiro_explorer_manage)
                        } else {
                            pluralStringResource(MR.plurals.neiro_explorer_selected, selected.size, selected.size)
                        },
                    )
                },
                navigateUp = navigator::pop,
                actions = {
                    if (selected.isEmpty()) {
                        AppBarActions(
                            persistentListOf(
                                AppBar.OverflowAction(
                                    stringResource(MR.strings.pref_invalidate_download_cache),
                                    MaterialSymbols.Rounded.Autorenew,
                                ) {
                                    explorer.reindex()
                                },
                            ),
                        )
                    } else {
                        AppBarActions(
                            persistentListOf(
                                AppBar.OverflowAction(
                                    stringResource(MR.strings.action_select_all),
                                    MaterialSymbols.Rounded.SelectAll,
                                ) {
                                    selected = shown.orEmpty().map { it.ref.key }.filterTo(HashSet()) { it !in busy }
                                },
                            ),
                        )
                    }
                },
                isActionMode = selected.isNotEmpty(),
                onCancelActionMode = { selected = emptySet() },
                scrollBehavior = scrollBehavior,
            )
        },
        bottomBar = { verbs.Bar(selections) },
    ) { padding ->
        if (shown == null) {
            LoadingScreen(Modifier.padding(padding))
            return@Scaffold
        }
        LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = padding) {
            // One item, so that the row coming in doesn't stay above what is seen
            item(key = "chips") {
                val files = all?.unclear(only)
                if (files != null) UnclearRow(files, isBusy = selected.isNotEmpty()) { unclear.ask(files.files) }
                Chips(
                    sort = sort,
                    onSort = { sort = it },
                    present = ExplorerModel.chips(list.orEmpty()),
                    statuses = statuses,
                    onStatuses = { statuses = it },
                    only = only?.let { onlyTitle },
                    onClearOnly = { only = null },
                )
            }
            if (shown.isEmpty()) {
                item(key = "empty") {
                    EmptyScreen(
                        stringRes = MR.strings.neiro_explorer_empty,
                        modifier = Modifier.fillParentMaxHeight(0.7f),
                    )
                }
            }
            items(shown, key = { it.ref.key }) { series ->
                val key = series.ref.key
                val isSelected = key in selected
                val isBusy = key in busy
                ExplorerRow(
                    title = series.title,
                    supporting = listOf(
                        series.sourceName,
                        pluralStringResource(
                            MR.plurals.neiro_explorer_chapters,
                            series.chapters.size,
                            series.chapters.size,
                        ),
                        size(series.bytes, series.sizeKnown),
                    ).dotted(),
                    status = statusLabel(series.status),
                    selected = isSelected,
                    modifier = Modifier.selectable(
                        enabled = !isBusy,
                        onClick = {
                            if (selected.isNotEmpty()) {
                                selected = if (isSelected) selected - key else selected + key
                            } else {
                                navigator.push(
                                    ExplorerSeriesRoute(series.ref.source, series.ref.series, series.manga?.id),
                                )
                            }
                        },
                        onLongClick = { selected = if (isSelected) selected - key else selected + key },
                    ),
                    busy = isBusy,
                )
            }
        }
    }
}

/** A series folder's downloaded chapters, with the same selection and verbs; without a selection, verbs for all. */
@Composable
fun ExplorerSeriesScreen(route: ExplorerSeriesRoute) {
    val navigator = LocalNavigator.current
    val explorer = remember { explorerGraph().downloadsExplorer }
    val all by rememberExplorerSeries(explorer)
    var sort by rememberSaveable { mutableStateOf(ExplorerSort.NAME) }
    var selected by rememberSaveable { mutableStateOf(emptySet<String>()) }
    val deleting by explorer.deleting.collectAsState()
    val unclear = metroViewModel<UnclearViewModel>()
    val series = all?.series?.firstOrNull {
        it.ref.source.equals(route.source, ignoreCase = true) && it.ref.series.equals(route.series, ignoreCase = true)
    }
    val chapters = series?.let { ExplorerModel.sortedChapters(it.chapters, sort) }
    val busy = series?.let { s -> deleting.filter { it.ref == s.ref }.mapTo(HashSet()) { it.key } }.orEmpty()
    val chosen = chapters.orEmpty().filter { collisionKey(it.file) in selected && collisionKey(it.file) !in busy }
    val verbs = rememberVerbs(explorer) { selected = emptySet() }
    LaunchedEffect(all, deleting) {
        if (all == null) return@LaunchedEffect
        val present = series?.chapters.orEmpty().mapTo(HashSet()) { collisionKey(it.file) }
        selected = selected.filterTo(HashSet()) { it in present && it !in busy }
    }

    UnclearSheet(unclear)
    Scaffold(
        topBar = { scrollBehavior ->
            AppBar(
                titleContent = {
                    AppBarTitle(
                        if (selected.isEmpty()) {
                            series?.title ?: route.series
                        } else {
                            pluralStringResource(MR.plurals.neiro_explorer_selected, selected.size, selected.size)
                        },
                        subtitle = series?.takeIf { selected.isEmpty() }?.let {
                            listOfNotNull(it.sourceName, statusLabel(it.status), size(it.bytes, it.sizeKnown))
                                .dotted()
                        },
                    )
                },
                navigateUp = navigator::pop,
                actions = {
                    when {
                        series == null || (busy.isNotEmpty() && selected.isEmpty()) -> Unit

                        selected.isEmpty() -> AppBarActions(verbs.actions(listOf(ExplorerSelection(series))))

                        else -> AppBarActions(
                            persistentListOf(
                                AppBar.OverflowAction(
                                    stringResource(MR.strings.action_select_all),
                                    MaterialSymbols.Rounded.SelectAll,
                                ) {
                                    selected = chapters.orEmpty().map { collisionKey(it.file) }
                                        .filterTo(HashSet()) { it !in busy }
                                },
                            ),
                        )
                    }
                },
                isActionMode = selected.isNotEmpty(),
                onCancelActionMode = { selected = emptySet() },
                scrollBehavior = scrollBehavior,
            )
        },
        bottomBar = {
            verbs.Bar(
                if (series == null ||
                    chosen.isEmpty()
                ) {
                    emptyList()
                } else {
                    listOf(ExplorerSelection(series, chosen))
                },
            )
        },
    ) { padding ->
        if (all == null) {
            LoadingScreen(Modifier.padding(padding))
            return@Scaffold
        }
        if (series == null || chapters.isNullOrEmpty()) {
            EmptyScreen(stringRes = MR.strings.neiro_explorer_empty, modifier = Modifier.padding(padding))
            return@Scaffold
        }
        LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = padding) {
            item(key = "chips") {
                Chips(sort = sort, onSort = { sort = it })
            }
            items(chapters, key = { it.file }) { chapter ->
                val key = collisionKey(chapter.file)
                val isSelected = key in selected
                val isBusy = key in busy
                ExplorerRow(
                    title = chapter.title,
                    supporting = size(chapter.bytes, chapter.bytes >= 0),
                    status = if (chapter.unclear != null) {
                        stringResource(MR.strings.neiro_unclear)
                    } else {
                        statusLabel(chapter.status)
                    },
                    selected = isSelected,
                    modifier = Modifier.selectable(
                        enabled = !isBusy,
                        onClick = {
                            when {
                                selected.isNotEmpty() -> selected = if (isSelected) selected - key else selected + key
                                chapter.unclear != null -> unclear.ask(listOf(series to chapter))
                            }
                        },
                        onLongClick = { selected = if (isSelected) selected - key else selected + key },
                    ),
                    busy = isBusy,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.selectable(onClick: () -> Unit, onLongClick: () -> Unit, enabled: Boolean = true) =
    fillMaxWidth().combinedClickable(enabled = enabled, onClick = onClick, onLongClick = onLongClick)

/**
 * A series or chapter row; [busy]: a delete is taking it, so it's dimmed and can't be picked. No spinner: an endless
 * animation per row redraws the screen all through a delete and slowed one down fivefold on the emulator.
 */
@Composable
internal fun ExplorerRow(
    title: String,
    supporting: String,
    status: String?,
    selected: Boolean,
    modifier: Modifier = Modifier,
    busy: Boolean = false,
) {
    ListItem(
        headlineContent = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = { Text(supporting, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        trailingContent = status?.let {
            {
                Text(
                    text = it,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        },
        modifier = modifier.alpha(if (busy) DISABLED_ALPHA else 1f).pickedRow(selected),
        // The mark is behind it
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

/** Sort (Size, Name), and the status filters present. */
@Composable
private fun Chips(
    sort: ExplorerSort,
    onSort: (ExplorerSort) -> Unit,
    present: Set<ExplorerStatus> = emptySet(),
    statuses: Set<ExplorerStatus> = emptySet(),
    onStatuses: (Set<ExplorerStatus>) -> Unit = {},
    only: String? = null,
    onClearOnly: () -> Unit = {},
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (only != null) {
            FilterChip(
                selected = true,
                onClick = onClearOnly,
                label = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(only, Modifier.widthIn(max = 160.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Icon(
                            MaterialSymbols.Rounded.Close,
                            contentDescription = stringResource(MR.strings.action_reset),
                            modifier = Modifier.padding(start = 8.dp).size(18.dp),
                        )
                    }
                },
            )
        }
        FilterChip(
            selected = sort == ExplorerSort.SIZE,
            onClick = { onSort(ExplorerSort.SIZE) },
            label = { Text(stringResource(MR.strings.neiro_explorer_size)) },
        )
        FilterChip(
            selected = sort == ExplorerSort.NAME,
            onClick = { onSort(ExplorerSort.NAME) },
            label = { Text(stringResource(MR.strings.neiro_explorer_name)) },
        )
        ExplorerStatus.entries.filter { it in present }.forEach { status ->
            FilterChip(
                selected = status in statuses,
                onClick = { onStatuses(if (status in statuses) statuses - status else statuses + status) },
                label = { Text(statusLabel(status).orEmpty()) },
            )
        }
    }
}

/** The verbs on a selection, and the dialogs they open (Move to…'s picker, Delete's confirmation). */
private class Verbs(
    private val explorer: DownloadsExplorer,
    private val onStarted: () -> Unit,
    private val open: (ExplorerSelection) -> Unit,
    private val showPicker: (List<ExplorerSelection>) -> Unit,
    private val showDelete: (List<ExplorerSelection>) -> Unit,
) {
    /** Open: one series that reads in the app, or one of its chapters of the database. */
    fun opens(selections: List<ExplorerSelection>): Boolean {
        val one = selections.singleOrNull() ?: return false
        if (!one.series.opens) return false
        return one.whole || one.chapters?.singleOrNull()?.chapter != null
    }

    /** Match: one series with unmatched rows, or one unmatched chapter. */
    fun matches(selections: List<ExplorerSelection>): Boolean {
        val one = selections.singleOrNull() ?: return false
        if (one.series.manga?.favorite != true) return false
        return if (one.whole) {
            one.series.status == ExplorerStatus.UNMATCHED
        } else {
            one.chapters?.singleOrNull()?.status == ExplorerStatus.UNMATCHED
        }
    }

    fun match(selection: ExplorerSelection) {
        val mangaId = selection.series.manga?.id ?: return
        val request = selection.chapters?.singleOrNull()?.chapter?.let { MatchRequest.Row(mangaId, it.id) }
            ?: MatchRequest.Sheet(mangaId)
        matchGraph().matchRequests.open(request)
    }

    fun toLocal(selections: List<ExplorerSelection>) {
        explorer.start { toLocal(selections) }
        onStarted()
    }

    @Composable
    fun actions(selections: List<ExplorerSelection>) = persistentListOf<AppBar.OverflowAction>().builder().apply {
        if (opens(selections)) {
            add(
                AppBar.OverflowAction(
                    title = stringResource(MR.strings.neiro_explorer_open),
                    icon = MaterialSymbols.AutoMirroredRounded.ArrowForward,
                ) {
                    open(selections.single())
                },
            )
        }
        if (matches(selections)) {
            add(
                AppBar.OverflowAction(
                    title = stringResource(MR.strings.neiro_explorer_match),
                    icon = MaterialSymbols.Rounded.Link,
                ) {
                    match(selections.single())
                },
            )
        }
        add(
            AppBar.OverflowAction(
                title = stringResource(MR.strings.neiro_explorer_move_to),
                icon = MaterialSymbols.Rounded.DriveFileMove,
            ) {
                showPicker(selections)
            },
        )
        add(
            AppBar.OverflowAction(
                title = stringResource(MR.strings.neiro_explorer_to_local),
                icon = MaterialSymbols.Rounded.Folder,
            ) {
                toLocal(selections)
            },
        )
        add(
            AppBar.OverflowAction(
                title = stringResource(MR.strings.action_delete),
                icon = MaterialSymbols.Rounded.Delete,
            ) {
                showDelete(selections)
            },
        )
    }.build()

    /** Nothing without a selection. */
    @Composable
    fun Bar(selections: List<ExplorerSelection>) = ActionGround(selections.takeIf { it.isNotEmpty() }) { shown, _ ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            actions(shown).forEach { TextButton(onClick = it.onClick) { Text(it.title) } }
        }
    }
}

@Composable
private fun rememberVerbs(explorer: DownloadsExplorer, onStarted: () -> Unit): Verbs {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    var picking by remember { mutableStateOf<List<ExplorerSelection>?>(null) }
    var deleting by remember { mutableStateOf<List<ExplorerSelection>?>(null) }

    picking?.let { selections ->
        MoveToDialog(
            explorer = explorer,
            exclude = selections.mapNotNull { it.series.manga?.id }.toSet(),
            onDismiss = { picking = null },
            onPick = { target ->
                picking = null
                explorer.start { moveTo(selections, target) }
                onStarted()
            },
        )
    }
    deleting?.let { selections ->
        val size = Formatter.formatShortFileSize(context, selections.sumOf { it.bytes })
        val question = stringResource(
            if (selections.all { it.sizeKnown }) {
                MR.strings.neiro_explorer_delete_size
            } else {
                MR.strings.neiro_explorer_delete_at_least
            },
            size,
        )
        val leaving = selections.sumOf { it.leaving }
        AlertDialog(
            onDismissRequest = { deleting = null },
            text = {
                Text(
                    if (leaving == 0) {
                        question
                    } else {
                        "$question ${pluralStringResource(MR.plurals.neiro_not_on_source_leave, leaving, leaving)}"
                    },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleting = null
                        explorer.start { delete(selections) }
                        onStarted()
                    },
                ) { Text(stringResource(MR.strings.action_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) { Text(stringResource(MR.strings.action_cancel)) }
            },
        )
    }
    return remember(explorer) {
        Verbs(
            explorer = explorer,
            onStarted = onStarted,
            open = open@{ selection ->
                val manga = selection.series.manga ?: return@open
                val chapter = selection.chapters?.singleOrNull()?.chapter
                if (chapter == null) {
                    navigator.push(MangaRoute(manga.id))
                } else {
                    context.startActivity(ReaderActivity.newIntent(context, manga.id, chapter.id))
                }
            },
            showPicker = { picking = it },
            showDelete = { deleting = it },
        )
    }
}

/** Move to…'s picker: the library's series, searched by title. */
@Composable
private fun MoveToDialog(
    explorer: DownloadsExplorer,
    exclude: Set<Long>,
    onDismiss: () -> Unit,
    onPick: (Manga) -> Unit,
) {
    val library by produceState<List<Pair<Manga, String>>?>(null) { value = explorer.library() }
    var query by rememberSaveable { mutableStateOf("") }
    val shown = library.orEmpty()
        .filter { (manga, _) ->
            val text = query.trim()
            manga.id !in exclude && (manga.title.contains(text, ignoreCase = true) || SeriesName.hasOther(manga, text))
        }
        .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.first.title })
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(MR.strings.neiro_explorer_move_to_title)) },
        text = {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    placeholder = { Text(stringResource(MR.strings.neiro_explorer_search)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                LazyColumn(
                    modifier = Modifier.heightIn(max = 360.dp),
                    contentPadding = PaddingValues(top = 8.dp),
                ) {
                    items(shown, key = { it.first.id }) { (manga, sourceName) ->
                        ListItem(
                            headlineContent = { Text(manga.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                            supportingContent = { Text(sourceName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            modifier = Modifier.selectable(
                                onClick = { onPick(manga) },
                                onLongClick = { onPick(manga) },
                            ),
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(MR.strings.action_cancel)) } },
    )
}
