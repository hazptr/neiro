package neiro.track

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavKey
import eu.kanade.presentation.category.visualName
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.relativeDateText
import eu.kanade.presentation.more.settings.screen.SettingsTrackingScreen
import eu.kanade.presentation.more.settings.screen.openSettings
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.datetime.TimeZoneContext
import kotlinx.serialization.Serializable
import mihon.app.di.appGraph
import mihon.core.metro.metroGraph
import mihon.core.navigation.LocalNavigator
import mihon.core.navigation.MangaRoute
import mihon.presentation.core.util.isTabletUi
import neiro.library.ViewMenuGraph
import neiro.look.ChoiceWords
import neiro.look.LinearProgressIndicator
import neiro.look.PlaceWord
import neiro.look.Quiet
import neiro.look.SectionHeader
import neiro.look.Word
import neiro.look.WordKind
import neiro.look.appLook
import neiro.look.dotted
import neiro.look.lookColors
import neiro.ui.SnackbarHost
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.FastScrollLazyVerticalGrid
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.plus
import kotlin.time.Duration.Companion.seconds

/**
 * What a scan tracked, and what it left: what is behind [door], or without one all of the last scan. [isAnswer]: the user
 * picks series in place of an answer to whether his library is tracked.
 */
@Serializable
data class TrackPageRoute(val door: TrackDoor? = null, val isAnswer: Boolean = false) : NavKey

/** MangaBaka's question, from the page. */
@Serializable
data object MangaBakaQuestionRoute : NavKey

@Composable
internal fun MangaBakaQuestionScreen() {
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    TrackingQuestionPage(TrackingQuestion.MangaBaka) { isYes ->
        context.metroGraph<AutoTrackingGraph>().libraryScan.matchWithMangaBaka(isYes)
        navigator.pop()
    }
}

/** Has the user pick what to track of a scope, on the page for it. Null while no series could go on a tracker of his. */
@Composable
internal fun trackDoor(isAnswer: Boolean = false): ((TrackScope) -> Unit)? {
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    val graph = remember { context.metroGraph<AutoTrackingGraph>() }
    val loggedIn by graph.logins.changes.collectAsState(remember { graph.logins.all() })
    val hasOwn = loggedIn.any { it.site != null }
    return { scope: TrackScope -> navigator.push(TrackPageRoute(graph.libraryScan.open(scope), isAnswer)) }
        .takeIf { hasOwn }
}

/** What a page covers. A category that is gone, or locked by now, isn't named. */
@Composable
private fun namesOf(scopes: List<TrackScope>): String {
    val context = LocalContext.current
    val graph = remember { context.metroGraph<ViewMenuGraph>() }
    val categories by remember { graph.getCategories.subscribe() }.collectAsStateWithLifecycle(emptyList())
    val locks by remember { graph.viewLocks.state }.collectAsStateWithLifecycle(graph.viewLocks.current)
    return scopes.mapNotNull { scope ->
        when (scope) {
            TrackScope.Library -> stringResource(MR.strings.label_library)

            is TrackScope.Category ->
                categories.find { it.id == scope.id }?.takeUnless { locks.isLockable(it.id) }?.visualName

            is TrackScope.Selection ->
                pluralStringResource(MR.plurals.neiro_restore_series, scope.ids.size, scope.ids.size)
        }
    }.joinToString()
}

@Composable
internal fun TrackPageScreen(route: TrackPageRoute) {
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    val isTabletUi = isTabletUi()
    val model = viewModel {
        val sources = context.appGraph.sourceManager
        context.metroGraph<AutoTrackingGraph>().run {
            TrackPageModel(
                scan = libraryScan,
                app = seriesTrackings,
                zone = TimeZoneContext.System.currentTimeZone(),
                sourceName = { sources.getOrStub(it).name },
                opened = route.door,
                isAnswer = route.isAnswer,
            )
        }
    }
    val state by model.state.collectAsStateWithLifecycle()
    val snackbars = remember { SnackbarHostState() }
    if (state?.scan is ScanState.Over) {
        LifecycleResumeEffect(model) {
            model.seen()
            onPauseOrDispose {}
        }
    }
    val picked by model.picked.collectAsStateWithLifecycle()
    picked.forEach { id -> key(id) { TrackMessages(snackbars, id) { navigator.push(MangaRoute(id)) } } }
    LaunchedEffect(model) {
        model.notChanged.collectLatest { names ->
            snackbars.showSnackbar(context.stringResource(MR.strings.neiro_tracking_not_changed, names.joinToString()))
        }
    }
    Searching(model)
    TrackPage(
        state = state,
        scope = namesOf(state?.view?.scopes ?: listOfNotNull(route.door?.scope)),
        tracker = model::tracker,
        onOpen = { navigator.push(MangaRoute(it.series.id)) },
        onAct = { row, act ->
            when (act) {
                Act.UNDO -> model.undo(row.series.id)
                Act.CHOOSE, Act.SEARCH -> model.openSearch(row)
                Act.RETRY -> model.retry(row.series.id)
                Act.LOG_IN -> navigator.openSettings(SettingsTrackingScreen, isTabletUi)
                Act.TRACK -> model.track(row.series.id)
            }
        },
        onStart = model::start,
        onCancel = model::cancel,
        onMangaBaka = { navigator.push(MangaBakaQuestionRoute) },
        onHold = model::hold,
        navigateUp = navigator::pop,
        snackbars = snackbars,
        choices = model.choices.collectAsStateWithLifecycle().value,
        onTick = model::tick,
        onAnswer = model::answer,
        onTo = model::setTo,
        onReady = model::trackReady,
    )
}

/** The list a series' entry is picked from, over the page. */
@Composable
private fun Searching(model: TrackPageModel) {
    val context = LocalContext.current
    val search = model.search.collectAsStateWithLifecycle().value ?: return
    MatchSheet(
        list = search.list,
        manga = search.manga,
        tracker = model::tracker,
        trackersOf = model::trackersOf,
        onPick = { match, isPrivate ->
            model.track(match, isPrivate) { names ->
                val words = context.stringResource(MR.strings.neiro_tracking_not_private, names.joinToString())
                val _ = context.toast(words, Toast.LENGTH_LONG)
            }
        },
        onNone = model::noneOfThese,
        onDismissRequest = model::closeSearch,
    )
}

/**
 * The page in its [state], null until that is known, for what [scope] says. [onHold]: the user wants the rows to stay
 * where they are, or not. He made these [choices] of what is ticked. [onAnswer] gets the ones of Check he saw, and [onReady]
 * the ready ones that are ticked. Both go where [onTo] was told last.
 */
@Composable
internal fun TrackPage(
    state: TrackPageState?,
    scope: String,
    tracker: (Long) -> Tracker?,
    onOpen: (TrackItem.Row) -> Unit,
    onAct: (TrackItem.Row, Act) -> Unit,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    onMangaBaka: () -> Unit,
    onHold: (Boolean) -> Unit,
    navigateUp: () -> Unit,
    snackbars: SnackbarHostState,
    choices: ReadyChoices.Choices = ReadyChoices.Choices(),
    onTick: (TrackItem.Row, isTicked: Boolean) -> Unit = { _, _ -> },
    onAnswer: (Collection<Long>) -> Unit = {},
    onTo: (TrackTo) -> Unit = {},
    onReady: (Collection<Long>) -> Unit = {},
) {
    var picked by rememberSaveable { mutableStateOf<TrackTab?>(null) }
    val lists = state?.lists.orEmpty()
    val open = lists.find { it.tab == picked } ?: lists.firstOrNull()
    // It stays in front when another comes in before it
    if (open != null) SideEffect { picked = open.tab }
    val sight = remember(open?.tab) { CheckSight() }
    val grids = TrackTab.entries.associateWith { key(it) { rememberLazyGridState() } }
    Scaffold(
        topBar = { scrollBehavior ->
            Column(Modifier.background(lookColors.bg)) {
                AppBar(
                    title = stringResource(MR.strings.action_track),
                    navigateUp = navigateUp,
                    actions = {
                        val end = Modifier.widthIn(max = 180.dp).padding(end = appLook.margin - 4.dp)
                        Quiet(scope, end, style = MaterialTheme.typography.bodyLarge)
                    },
                    scrollBehavior = scrollBehavior,
                )
                val sides = WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)
                Column(Modifier.windowInsetsPadding(sides)) {
                    state?.let { Head(it.scan, scope.takeIf { _ -> it.view.door != null }, onStart, onCancel) }
                    val hidden = state?.view?.hidden ?: 0
                    if (hidden > 0) {
                        Quiet(
                            stringResource(MR.strings.neiro_track_hidden, hidden),
                            Modifier.padding(horizontal = appLook.margin).padding(bottom = 12.dp),
                        )
                    }
                    if (open != null) {
                        ChoiceWords(
                            words = lists.map { list ->
                                PlaceWord(nameOf(list.tab), count = list.count) { picked = list.tab }
                            },
                            selected = lists.indexOf(open),
                            kind = WordKind.PLACES,
                        )
                    }
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbars) },
        bottomBar = {
            when (open?.tab) {
                TrackTab.CHECK -> CheckFoot(
                    sight = sight,
                    rows = remember(open) { open.items.filterIsInstance<TrackItem.Row>() },
                    choices = choices,
                    checkOn = state?.checkOn.orEmpty().mapNotNull(tracker),
                    to = state?.to ?: TrackTo(),
                    onTo = onTo,
                    onAnswer = onAnswer,
                )

                TrackTab.READY -> ReadyFoot(
                    rows = remember(open) { open.items.filterIsInstance<TrackItem.Row>() },
                    choices = choices,
                    readyOn = state?.readyOn.orEmpty().mapNotNull(tracker),
                    to = state?.to ?: TrackTo(),
                    onTo = onTo,
                    onTrack = onReady,
                )

                else -> Unit
            }
        },
    ) { contentPadding ->
        if (state == null || open == null) return@Scaffold
        if (open.tab == TrackTab.CHECK) {
            CheckRows(
                rows = remember(open) { open.items.filterIsInstance<TrackItem.Row>() },
                choices = choices,
                sight = sight,
                onOpen = onOpen,
                onTick = onTick,
                modifier = Modifier.padding(contentPadding),
            )
            return@Scaffold
        }
        key(open.tab) {
            Rows(
                list = open,
                grid = grids.getValue(open.tab),
                contentPadding = contentPadding,
                row = { row, place ->
                    if (open.tab == TrackTab.READY) {
                        ReadyRow(row, row.isTicked(choices), onOpen, onTick, place)
                    } else {
                        TrackRow(row, tracker, onOpen, onAct, place)
                    }
                },
                onMangaBaka = onMangaBaka.takeIf { open.tab == TrackTab.NOT_TRACKED && state.isWithoutMangaBaka },
                onHold = onHold,
            )
        }
    }
}

@Composable
private fun nameOf(tab: TrackTab): String = stringResource(
    when (tab) {
        TrackTab.TRACKED -> MR.strings.action_filter_tracked
        TrackTab.READY -> MR.strings.neiro_scan_ready_one
        TrackTab.CHECK -> MR.strings.neiro_check
        TrackTab.NOT_TRACKED -> MR.strings.neiro_not_tracked
    },
)

/**
 * How the [scan] stands, of the library or only a [scope]. How one ended before the page was opened is only said when nothing
 * came of it. The library can always be scanned anew.
 */
@Composable
private fun Head(scan: ScanState, scope: String?, onStart: () -> Unit, onCancel: () -> Unit) {
    var wasRunning by rememberSaveable { mutableStateOf(false) }
    val running = scan as? ScanState.Running
    if (running != null) SideEffect { wasRunning = true }
    val isOld = scan is ScanState.Over && !wasRunning && scan != NOTHING_NEW
    if (isOld && scope != null) return
    val words =
        if (scan == ScanState.None || isOld) {
            scope ?: stringResource(MR.strings.neiro_scan_library)
        } else {
            scanWords(scan)
        }
    Column(Modifier.fillMaxWidth().padding(horizontal = appLook.margin).padding(bottom = 12.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = running?.let {
                    listOf(words, stringResource(MR.strings.neiro_track_progress, it.done, it.total)).dotted()
                } ?: words,
                // TalkBack says that it began, waits or ended, not each number
                modifier = Modifier.weight(1f).clearAndSetSemantics {
                    contentDescription = words
                    liveRegion = LiveRegionMode.Polite
                },
                color = lookColors.ink,
                style = appLook.fitted(MaterialTheme.typography.bodyLarge, words),
            )
            val end = Modifier.offset(x = 12.dp)
            when (scan) {
                is ScanState.Running ->
                    Word(stringResource(MR.strings.action_cancel), onCancel, end, color = lookColors.accent)

                else -> if (scan == ScanState.None || scope == null) {
                    Word(stringResource(MR.strings.neiro_scan_start), onStart, end, color = lookColors.accent)
                }
            }
        }
        if (running != null) {
            LinearProgressIndicator(
                { running.done / running.total.coerceAtLeast(1).toFloat() },
                Modifier.fillMaxWidth().clearAndSetSemantics {},
                isStill = running.waitsFor != null,
            )
        }
    }
}

@Composable
private fun Rows(
    list: TrackList,
    grid: LazyGridState,
    contentPadding: PaddingValues,
    row: @Composable (TrackItem.Row, Modifier) -> Unit,
    onMangaBaka: (() -> Unit)?,
    onHold: (Boolean) -> Unit,
) {
    val moves = remember { RowMoves() }
    var isTouched by remember { mutableStateOf(false) }
    val isLetIn = StaysPut(grid, moves, isTouched, onHold)
    // What comes in on top is to be seen by who is there
    val first = list.items.firstOrNull()
    val wasFirst = remember { mutableStateOf(first?.key) }
    SideEffect {
        if (wasFirst.value != first?.key && isLetIn) grid.requestScrollToItem(0)
        wasFirst.value = first?.key
    }
    val width = 380.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
    FastScrollLazyVerticalGrid(
        columns = GridCells.Adaptive(width),
        modifier = Modifier.fillMaxSize().pointerInput(moves) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                // It can still be scrolled with
                if (moves.isJustNow) down.consume()
                isTouched = true
                try {
                    do {
                        val now = awaitPointerEvent(PointerEventPass.Initial)
                    } while (now.changes.any { it.pressed })
                } finally {
                    isTouched = false
                }
            }
        },
        state = grid,
        contentPadding = contentPadding + PaddingValues(vertical = 8.dp),
        topContentPadding = contentPadding.calculateTopPadding(),
    ) {
        if (onMangaBaka != null) {
            item(key = "mangabaka", span = { GridItemSpan(maxLineSpan) }, contentType = "mangabaka") {
                MatchMangaBakaRow(isOn = false) { onMangaBaka() }
            }
        }
        items(
            items = list.items,
            key = { it.key },
            span = { GridItemSpan(if (it is TrackItem.Day) maxLineSpan else 1) },
            contentType = { it::class },
        ) { item ->
            when (item) {
                is TrackItem.Day -> SectionHeader(relativeDateText(item.day), Modifier.animateItem())
                is TrackItem.Row -> row(item, Modifier.animateItem())
            }
        }
    }
}

/**
 * Has the rows stay where they are ([onHold]) while the user touches or scrolls them or is further down, and a moment
 * longer. Returns whether they may move.
 */
@Composable
private fun StaysPut(grid: LazyGridState, moves: RowMoves, isTouched: Boolean, onHold: (Boolean) -> Unit): Boolean {
    var isLetIn by remember { mutableStateOf(!grid.canScrollBackward) }
    val touched by rememberUpdatedState(isTouched)
    val hold by rememberUpdatedState(onHold)
    LaunchedEffect(grid) {
        snapshotFlow { touched || grid.isScrollInProgress || grid.canScrollBackward }.collectLatest { isBusy ->
            if (!isBusy && !isLetIn) delay(REST)
            isLetIn = !isBusy
            hold(isBusy)
        }
    }
    LaunchedEffect(grid) {
        snapshotFlow { grid.layoutInfo }.collect { info ->
            moves.placed(info.visibleItemsInfo.associate { it.key to it.index }, info.beforeContentPadding)
        }
    }
    return isLetIn
}

private val TrackItem.key: Any
    get() = when (this) {
        is TrackItem.Day -> day.toString()
        is TrackItem.Row -> series.id
    }

private val NOTHING_NEW = ScanState.Over(0, 0, 0)
private val REST = 2.seconds
