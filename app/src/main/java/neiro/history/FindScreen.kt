package neiro.history

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.kanade.presentation.history.HistoryUiModel
import eu.kanade.tachiyomi.ui.history.HistoryViewModel
import eu.kanade.tachiyomi.util.lang.toLocalDate
import kotlinx.datetime.TimeZoneContext
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.FilterList
import mihon.presentation.core.util.isTabletUi
import neiro.chapters.ScrollingChipRow
import neiro.chapters.SheetChip
import neiro.home.CoversHomeWords
import neiro.library.GridCover
import neiro.look.LocalBarScroll
import neiro.look.appLook
import neiro.look.grouped
import neiro.look.lookColors
import neiro.look.lookCoverShape
import neiro.scroll.monthLabels
import neiro.story.Quiet
import neiro.story.Word
import neiro.ui.SearchField
import neiro.ui.SnackbarHost
import neiro.ui.keepHorizontalSwipes
import tachiyomi.core.common.preference.TriState
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.FastScrollLazyVerticalGrid
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.screens.EmptyScreenAction
import tachiyomi.presentation.core.util.plus

/** [history], or [find] in its place while that is open. */
@Composable
fun HistoryOrFind(
    find: HistoryFind,
    selection: HistorySelection,
    snackbarHostState: SnackbarHostState,
    onOpen: (mangaId: Long) -> Unit,
    onDialog: (HistoryViewModel.Dialog) -> Unit,
    history: @Composable () -> Unit,
) {
    val asked by find.asked.collectAsStateWithLifecycle()
    // Its list is where it was when Find is left
    val places = rememberSaveableStateHolder()
    when (val now = asked) {
        null -> places.SaveableStateProvider(HISTORY, history)
        else -> FindScreen(find, now, selection, snackbarHostState, onOpen, onDialog)
    }
}

@Composable
private fun FindScreen(
    find: HistoryFind,
    asked: Asked,
    selection: HistorySelection,
    snackbarHostState: SnackbarHostState,
    onOpen: (mangaId: Long) -> Unit,
    onDialog: (HistoryViewModel.Dialog) -> Unit,
) {
    val found by find.found.collectAsStateWithLifecycle()
    val shown = found?.shown.orEmpty()
    val focus = LocalFocusManager.current
    // The field comes back after a selection as it was, without the keyboard
    val field = rememberSaveableStateHolder()
    CoversHomeWords()
    LocalBarScroll.current?.Stay()
    BackHandler(enabled = !selection.isOn) { find.search(null) }
    Scaffold(
        topBar = { scrollBehavior ->
            Column(Modifier.background(lookColors.bg)) {
                if (!historySelectionBar(selection, shown, onDialog, scrollBehavior, series = true)) {
                    val search = stringResource(MR.strings.action_search)
                    val count = stringResource(MR.strings.neiro_history_find, grouped(shown.size))
                    field.SaveableStateProvider(FIELD) {
                        FindField(asked, if (shown.isEmpty()) search else count, find::search)
                    }
                }
                FindWords(asked, shown.size, enabled = !selection.isOn) {
                    focus.clearFocus()
                    find.tap(it)
                }
            }
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    ) { contentPadding ->
        val result = found ?: return@Scaffold
        if (shown.isEmpty()) {
            val showAll = EmptyScreenAction(
                stringRes = MR.strings.neiro_uploads_show_all,
                icon = MaterialSymbols.Rounded.FilterList,
                onClick = find::showAll,
            )
            EmptyScreen(
                stringRes = if (result.isAnythingRead) {
                    MR.strings.error_no_match
                } else {
                    MR.strings.information_no_recent_manga
                },
                modifier = Modifier.padding(contentPadding).imePadding(),
                actions = listOf(showAll).takeIf { result.isAnythingRead && asked.words.isNotEmpty() },
            )
        } else {
            PickingHistory(selection, shown) {
                FoundCovers(find, result, contentPadding, onOpen)
            }
        }
    }
}

/** The field of the library and Browse, with the keyboard up when it opens. */
@Composable
private fun FindField(asked: Asked, placeholder: String, onSearch: (String?) -> Unit) {
    val focusRequester = remember { FocusRequester() }
    var text by rememberSaveable { mutableStateOf(asked.query) }
    var isNew by rememberSaveable { mutableStateOf(asked.query.isEmpty()) }
    LaunchedEffect(Unit) {
        if (isNew) focusRequester.requestFocus()
        isNew = false
    }
    SearchField(
        query = text,
        placeholder = placeholder,
        onQueryChange = {
            text = it
            onSearch(it)
        },
        menu = emptyList(),
        focusRequester = focusRequester,
        modifier = Modifier.windowInsetsPadding(
            WindowInsets.systemBars.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top),
        ),
        onBack = { onSearch(null) },
    )
}

@Composable
private fun FindWords(asked: Asked, shown: Int, enabled: Boolean, onTap: (FindWord) -> Unit) {
    val row = Modifier
        .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
        .fillMaxWidth()
        .then(appLook.chipRow())
        .keepHorizontalSwipes()
    val only = stringResource(MR.strings.neiro_chapters_only)
    val off = stringResource(MR.strings.neiro_chapters_off)
    val count = stringResource(MR.strings.neiro_history_shown, grouped(shown))
    ScrollingChipRow(modifier = row, contentPadding = 16.dp) {
        FindWord.entries.forEach { word ->
            val state = asked.state(word)
            val isOn = state != TriState.DISABLED
            SheetChip(
                label = stringResource(word.label(state)),
                selected = isOn,
                role = Role.Button,
                onClick = { onTap(word) },
                modifier = Modifier.semantics { stateDescription = if (isOn) "$only, $count" else off },
                enabled = enabled,
            )
        }
    }
}

@Composable
private fun FoundCovers(
    find: HistoryFind,
    found: Found,
    contentPadding: PaddingValues,
    onOpen: (mangaId: Long) -> Unit,
) {
    val look = appLook
    val grid = find.grid
    // With the covers, so they are never drawn at another place first
    Snapshot.withoutReadObservation { find.place(found) }
    val focus = LocalFocusManager.current
    LaunchedEffect(grid) {
        snapshotFlow { grid.isScrollInProgress }.collect { if (it) focus.clearFocus() }
    }
    val day = rememberReadDay()
    val zone = TimeZoneContext.System.currentTimeZone()
    // Large text gets wider covers, or the day under them is cut
    val width = (if (isTabletUi()) 104.dp else 78.dp) * LocalDensity.current.fontScale.coerceAtLeast(1f)
    FastScrollLazyVerticalGrid(
        columns = GridCells.Adaptive(width),
        state = grid,
        contentPadding = contentPadding + PaddingValues(horizontal = look.margin, vertical = 8.dp),
        topContentPadding = contentPadding.calculateTopPadding(),
        horizontalArrangement = Arrangement.spacedBy(look.gap),
        labels = monthLabels(found.shown),
    ) {
        items(found.shown, key = { it.item.mangaId }, contentType = { "cover" }) { row ->
            FoundCover(
                row = row,
                day = row.item.readAt?.let { day(it.toLocalDate(zone)) }.orEmpty(),
                onOpen = { onOpen(row.item.mangaId) },
                modifier = Modifier.animateItem(),
            )
        }
        if (found.hidden > 0) {
            item(key = "hidden", span = { GridItemSpan(maxLineSpan) }, contentType = "hidden") {
                Row(
                    modifier = Modifier.animateItem().fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Quiet(stringResource(MR.strings.neiro_history_hidden, grouped(found.hidden)))
                    Word(
                        text = stringResource(MR.strings.neiro_uploads_show_all),
                        onClick = find::showAll,
                        color = lookColors.accent,
                    )
                }
            }
        }
    }
}

/** A series read: a tap opens it, or picks it while others are picked. */
@Composable
private fun FoundCover(row: HistoryUiModel.Item, day: String, onOpen: () -> Unit, modifier: Modifier) {
    val series = row.item
    val pick = rememberPick(series.mangaId) ?: return
    Column(
        modifier
            .padding(bottom = 8.dp)
            .clip(lookCoverShape(MaterialTheme.shapes.extraSmall))
            .combinedClickable(
                role = Role.Button,
                onLongClickLabel = stringResource(MR.strings.neiro_match_select),
                onLongClick = pick.hold,
                onClick = pick.toggle ?: onOpen,
            )
            .semantics {
                contentDescription = "${series.title}, $day"
                if (pick.isPicked) selected = true
            },
    ) {
        GridCover(series.coverData, series.title, pick.isPicked)
        Column(Modifier.clearAndSetSemantics {}.padding(top = 4.dp, bottom = 4.dp)) {
            Text(
                text = series.title,
                style = appLook.fitted(MaterialTheme.typography.labelMedium, series.title).copy(hyphens = Hyphens.Auto),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Quiet(day, style = MaterialTheme.typography.bodySmall)
        }
    }
}

private const val HISTORY = "history"
private const val FIELD = "field"
