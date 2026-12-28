package neiro.home

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Process
import android.os.SystemClock
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.ReportDrawnWhen
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation3.runtime.result.ResultEffect
import dev.icerock.moko.resources.StringResource
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metrox.viewmodel.metroViewModel
import eu.kanade.tachiyomi.data.library.LibraryUpdateWorker
import eu.kanade.tachiyomi.ui.home.HomeRoute
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import eu.kanade.tachiyomi.util.system.workManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import mihon.core.metro.metroGraph
import mihon.core.navigation.LocalNavigator
import mihon.core.navigation.MangaRoute
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Book
import mihon.icons.materialsymbols.rounded.DoneAll
import mihon.icons.materialsymbols.roundedfilled.VisibilityOff
import neiro.discover.NotInterested
import neiro.discover.TryNext
import neiro.discover.TryNextSeries
import neiro.library.AddSeriesDialogs
import neiro.library.SeriesKey
import neiro.look.KeepsLastTab
import neiro.look.LocalBarScroll
import neiro.look.PictureEdge
import neiro.look.WORDS_HEIGHT
import neiro.look.Widths
import neiro.look.appLook
import neiro.look.lookColors
import neiro.preview.SeriesPullRefresh
import neiro.setup.emptyLibraryActions
import neiro.track.TrackMessages
import neiro.tray.coverTaps
import neiro.ui.SnackbarHost
import neiro.undo.ReadMarks
import neiro.undo.offerUndo
import neiro.updates.UpdateNotices
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.interactor.GetChapter
import tachiyomi.domain.manga.model.Manga
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import tachiyomi.presentation.core.util.collectAsState
import kotlin.time.Duration.Companion.seconds

/** Home's Reading: the page the user stopped on, the covers of what else they're in, and what to try next. */
@Composable
fun HomeTab() {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val graph = remember { context.metroGraph<HomeUiGraph>() }
    val data = graph.homeData
    val content by data.content.collectAsStateWithLifecycle()
    val tryNext by graph.tryNext.row.collectAsStateWithLifecycle()
    val snackbars = remember { SnackbarHostState() }
    val words = LocalHomeWords.current
    val scroll = words?.scroll ?: rememberScrollState()

    val isRead = content != null
    KeepsLastTab(!isRead)
    LaunchedEffect(isRead) {
        val first = content ?: return@LaunchedEffect
        // The splash goes when the picture is there too, not before it
        val _ = first.reading.firstOrNull()?.page?.file?.let { PageImages.load(it) }
        if ((activity as? MainActivity)?.ready == false) {
            logcat {
                "Home: on screen ${SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()} ms after start"
            }
            activity.ready = true
        }
    }
    ReportDrawnWhen { isRead }
    LoadContinueAhead(graph, content?.reading?.firstOrNull()?.takeUnless { it.isUpToDate })

    suspend fun offerUndo(message: StringResource, undo: () -> Unit) {
        if (snackbars.offerUndo(context, context.stringResource(message))) undo()
    }

    fun hide(key: SeriesKey) {
        data.setHidden(key, true)
        scope.launch { offerUndo(MR.strings.neiro_home_hidden) { data.setHidden(key, false) } }
    }

    val actions = remember {
        HomeActions(
            read = { series, image, frame ->
                if (series.isUpToDate || series.isMissing) {
                    navigator.push(MangaRoute(series.mangaId))
                } else {
                    HomeReader.open(context, series, image, frame)
                }
            },
            openSeries = { navigator.push(MangaRoute(it.mangaId)) },
            readNew = { context.startActivity(ReaderActivity.newIntent(context, it.mangaId, it.chapterId)) },
            openNew = { navigator.push(MangaRoute(it.mangaId)) },
            hide = { hide(it.key) },
            markRead = { series ->
                scope.launch {
                    val _ = graph.readMarks.mark(read = true, snackbars) {
                        listOfNotNull(graph.getChapter.await(series.chapterId))
                    }
                }
            },
        )
    }
    val add = metroViewModel<HomeViewModel>().add
    AddSeriesDialogs(add)
    TrackMessages(snackbars)
    val tryNextActions = remember(add) {
        TryNextActions(
            open = { navigator.push(MangaRoute(it.mangaId, fromSource = it.reason is TryNextSeries.Reason.Like)) },
            add = { add.start(it.best) },
            notForMe = { suggestion ->
                val title = suggestion.best.title
                graph.notInterested.add(title)
                scope.launch {
                    offerUndo(MR.strings.neiro_try_next_not_for_me) { graph.notInterested.remove(title) }
                }
            },
            hide = { hide(it.key) },
        )
    }
    val onUpdate: () -> Unit = {
        scope.launch {
            val started = LibraryUpdateWorker.startNow(context.workManager)
            if (!started) UpdateNotices.alreadyRunning(snackbars, context, MR.strings.update_already_running, navigator)
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbars) },
    ) { padding ->
        val shown = content ?: return@Scaffold
        if (shown.reading.isEmpty() && tryNext.isNullOrEmpty()) {
            if (shown.complete && tryNext != null) {
                SeriesPullRefresh(
                    refreshing = false,
                    enabled = true,
                    onRefresh = onUpdate,
                    indicatorPadding = PaddingValues(top = padding.calculateTopPadding()),
                ) {
                    EmptyScreen(
                        stringRes = MR.strings.neiro_home_empty,
                        modifier = Modifier.padding(padding),
                        actions = emptyLibraryActions(),
                    )
                }
            }
            return@Scaffold
        }
        HomePage(
            content = shown,
            alsoNew = data.alsoNew,
            scroll = scroll,
            padding = padding,
            actions = actions,
            onUpdate = onUpdate,
            tryNext = tryNext,
            tryNextActions = tryNextActions,
            added = add.added,
            onAdded = {
                scope.launch {
                    snackbars.currentSnackbarData?.dismiss()
                    val _ = snackbars.showSnackbar(context.stringResource(MR.strings.in_library))
                }
            },
        )
    }
}

/** Loads the start of [first]'s next chapter while Home stays on screen, for who wants that. */
@Composable
private fun LoadContinueAhead(graph: HomeUiGraph, first: HomeSeries?) {
    val isOn by remember { HomePreferences.instance.loadAhead }.collectAsState()
    if (!isOn || first == null || !isCurrentTab(HomeRoute)) return
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(first.chapterId, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            // Someone who goes on at once is better off without it
            delay(1.seconds)
            graph.loadAhead.load(first)
        }
    }
}

/** What can be done with a series on Home. */
@Immutable
internal class HomeActions(
    /** Reads on, or opens a series that has nothing to go on with; with the picture shown and its place in the window, which the reader opens from. */
    val read: (HomeSeries, Bitmap?, Rect?) -> Unit,
    val openSeries: (HomeSeries) -> Unit,
    val readNew: (NewSeries) -> Unit,
    val openNew: (NewSeries) -> Unit,
    val hide: (HomeSeries) -> Unit,
    val markRead: (HomeSeries) -> Unit,
)

/**
 * The pages of the series being read. Home goes to the first when another was read last or the one shown was read to
 * its end, and on a tap on its tab. So does the [row] a wide window has them in.
 */
@Composable
private fun rememberHomePager(content: HomeContent, scroll: ScrollState, row: ScrollState): PagerState {
    val pager = rememberPagerState { content.reading.size }
    val scope = rememberCoroutineScope()
    // Another series read last: Home goes to it. Otherwise the one swiped to stays, wherever it moves in the list
    val first = content.reading.firstOrNull()?.mangaId
    var lastFirst by rememberSaveable { mutableStateOf(first) }
    val before = remember { mutableListOf<HomeSeries>() }
    SideEffect {
        val startsOver = HomeChoice.startsOver(before, pager.currentPage, content.reading)
        before.clear()
        before += content.reading
        if (first != lastFirst || startsOver) {
            lastFirst = first
            if (first != null) pager.requestScrollToPage(0)
            scope.launch { row.scrollTo(0) }
        }
    }
    ResultEffect<Unit>(resultKey = HomeRoute.reselectEventKey) {
        scope.launch { scroll.animateScrollTo(0) }
        scope.launch { row.animateScrollTo(0) }
        if (content.reading.isNotEmpty()) scope.launch { pager.animateScrollToPage(0) }
    }
    return pager
}

@Composable
internal fun HomePage(
    content: HomeContent,
    alsoNew: StateFlow<List<NewSeries>?>,
    scroll: ScrollState,
    padding: PaddingValues,
    actions: HomeActions,
    onUpdate: () -> Unit,
    /** Null until it's known. */
    tryNext: List<TryNextSeries>?,
    tryNextActions: TryNextActions,
    /** The series added to the library from here, and what tells of it: a tray does so itself. */
    added: Flow<Manga>,
    onAdded: () -> Unit,
) {
    LocalBarScroll.current?.Follow(scroll)
    val row = rememberScrollState()
    val pager = rememberHomePager(content, scroll, row)
    val look = appLook
    val words = LocalHomeWords.current
    val tray = rememberTryNextTray(
        row = tryNext.orEmpty(),
        scroll = scroll,
        bar = padding.calculateBottomPadding(),
        onOpenPage = tryNextActions.open,
    )
    val actionsInRow = remember(tryNextActions, tray) { tray.holding(tryNextActions) }
    LaunchedEffect(added) { added.collect { if (it.id != tray.openId) onAdded() } }
    val bottom = padding.calculateBottomPadding()
    val top = padding.calculateTopPadding()
    val taps = Modifier.coverTaps(tray.taps, { it < tray.rowFoot - scroll.value }, tray::twice).then(tray.touches.on)
    val page: @Composable (@Composable ColumnScope.() -> Unit) -> Unit = { shown ->
        SeriesPullRefresh(
            refreshing = false,
            enabled = true,
            onRefresh = onUpdate,
            indicatorPadding = PaddingValues(top = top),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scroll)
                    .onPlaced { tray.page = it }
                    .padding(bottom = bottom),
                content = shown,
            )
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().onPlaced { words?.page = it }) {
        val width = maxWidth
        val bar = bottom + hiddenNavigationBar()
        val height = maxHeight - bar
        if (width >= Widths.WIDE) {
            Box(taps) {
                page {
                    Spacer(Modifier.height(top + HEADER - WORDS_HEIGHT))
                    // In line with the row, clear of a camera
                    val sides = WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)
                    HomeWordsSlot(Modifier.windowInsetsPadding(sides))
                    val new by alsoNew.collectAsStateWithLifecycle()
                    SideBySide(content.reading, new, tryNext, height, top, row, tray, actions, actionsInRow)
                    Spacer(Modifier.height(24.dp))
                }
                ClockVeil(top, lookColors.bg, { scroll.value.toFloat() }) { 0f }
                BarGround(bar, scroll)
            }
            return@BoxWithConstraints
        }
        var pictureHeight by remember { mutableIntStateOf(0) }
        Box(taps) {
            page {
                if (content.reading.isEmpty()) {
                    Spacer(Modifier.height(top + if (words != null) HEADER else 0.dp))
                    if (tryNext != null) TryNextWall(tryNext, width, tray, actionsInRow)
                } else {
                    // Its room is kept until the row is there, so the picture stays as it is
                    val next: @Composable (Dp) -> Unit = {
                        if (tryNext != null) TryNextRow(tryNext, tray, actionsInRow, cover = it)
                    }
                    val under = next.takeUnless { tryNext?.isEmpty() == true }
                    Hero(content.reading, pager, height, top, actions, under) { pictureHeight = it }
                }
            }
            ClockVeil(top, lookColors.bg, { scroll.value.toFloat() }) {
                if (content.reading.isEmpty()) 0f else pictureHeight - look.pictureCut(PictureEdge.FOOT, width).toPx()
            }
            BarGround(bar, scroll)
        }
    }
}

/** Behind a bar that floats, [height] high with its margins: the lines under the covers show there only once scrolled. */
@Composable
internal fun BoxScope.BarGround(height: Dp, scroll: ScrollState) {
    val ground = lookColors.bg
    Spacer(
        Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(height).drawBehind {
            drawRect(ground, alpha = (1f - scroll.value / 48.dp.toPx()).coerceAtLeast(0f))
        },
    )
}

internal fun menuOf(series: HomeSeries, actions: HomeActions): List<HomeMenuItem> = listOfNotNull(
    HomeMenuItem(MR.strings.action_show_manga, MaterialSymbols.Rounded.Book) { actions.openSeries(series) },
    HomeMenuItem(MR.strings.action_mark_as_read, MaterialSymbols.Rounded.DoneAll) { actions.markRead(series) }
        .takeUnless { series.isUpToDate },
    HomeMenuItem(MR.strings.neiro_home_hide, MaterialSymbols.RoundedFilled.VisibilityOff) { actions.hide(series) },
)

/** What Home's screen needs of the app. */
@ContributesTo(AppScope::class)
interface HomeUiGraph {
    val homeData: HomeData
    val loadAhead: LoadAhead
    val tryNext: TryNext
    val notInterested: NotInterested
    val getChapter: GetChapter
    val readMarks: ReadMarks
}
