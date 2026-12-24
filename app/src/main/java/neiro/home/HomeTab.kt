package neiro.home

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Process
import android.os.SystemClock
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.ReportDrawnWhen
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.result.ResultEffect
import coil3.compose.AsyncImage
import dev.icerock.moko.resources.StringResource
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import eu.kanade.domain.chapter.interactor.SetReadStatus
import eu.kanade.presentation.manga.components.MangaCover
import eu.kanade.presentation.util.formatChapterNumber
import eu.kanade.tachiyomi.data.library.LibraryUpdateWorker
import eu.kanade.tachiyomi.ui.home.HomeRoute
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.util.system.workManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import mihon.core.metro.metroGraph
import mihon.core.navigation.LocalNavigator
import mihon.core.navigation.MangaRoute
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Book
import mihon.icons.materialsymbols.rounded.DoneAll
import mihon.icons.materialsymbols.rounded.MoreVert
import mihon.icons.materialsymbols.roundedfilled.VisibilityOff
import neiro.discover.NotInterested
import neiro.discover.TryNext
import neiro.discover.TryNextSeries
import neiro.library.AddSeries
import neiro.library.AddSeriesDialogs
import neiro.look.MainButton
import neiro.look.PictureEdge
import neiro.look.appLook
import neiro.look.lookColors
import neiro.preview.Banner
import neiro.preview.BannerPicture
import neiro.preview.SeriesPullRefresh
import neiro.preview.UPPER_PART
import neiro.preview.rememberBanner
import neiro.series.SeriesKey
import neiro.setup.emptyLibraryActions
import neiro.setup.rememberGetSource
import neiro.tray.coverTaps
import neiro.ui.keepHorizontalSwipes
import neiro.updates.UpdateNotices
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.interactor.GetChapter
import tachiyomi.domain.manga.model.Manga
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import java.io.File
import kotlin.math.roundToInt
import androidx.compose.ui.geometry.Rect as ComposeRect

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
    // What waits is read after what is on screen first
    val tryNext = if (content != null) graph.tryNext.row.collectAsStateWithLifecycle().value else null
    val snackbars = remember { SnackbarHostState() }
    val words = LocalHomeWords.current
    val scroll = words?.scroll ?: rememberScrollState()

    val isRead = content != null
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

    suspend fun offerUndo(message: StringResource, undo: () -> Unit) {
        snackbars.currentSnackbarData?.dismiss()
        val result = snackbars.showSnackbar(
            message = context.stringResource(message),
            actionLabel = context.stringResource(MR.strings.neiro_action_undo),
            duration = SnackbarDuration.Long,
        )
        if (result == SnackbarResult.ActionPerformed) undo()
    }

    fun hide(key: SeriesKey) {
        data.setHidden(key, true)
        scope.launch { offerUndo(MR.strings.neiro_home_hidden) { data.setHidden(key, false) } }
    }

    val actions = remember {
        HomeActions(
            read = { series, image, frame ->
                if (series.isUpToDate) {
                    navigator.push(MangaRoute(series.mangaId))
                } else {
                    HomeReader.open(context, series, image, frame)
                }
            },
            openSeries = { navigator.push(MangaRoute(it.mangaId)) },
            hide = { hide(it.key) },
            markRead = { series ->
                scope.launch(Dispatchers.IO) {
                    val chapter = graph.getChapter.await(series.chapterId) ?: return@launch
                    val _ = graph.setReadStatus.await(true, chapter)
                }
            },
        )
    }
    val add = remember { graph.addSeries }
    AddSeriesDialogs(add)
    val tryNextActions = remember {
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
            val message = if (started) MR.strings.updating_library else MR.strings.update_already_running
            UpdateNotices.started(snackbars, context, message, navigator)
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

/** What can be done with a series on Home. */
@Immutable
private class HomeActions(
    /** Reads on, or opens a series that has nothing to go on with; with the picture shown and its place in the window, which the reader opens from. */
    val read: (HomeSeries, Bitmap?, Rect?) -> Unit,
    val openSeries: (HomeSeries) -> Unit,
    val hide: (HomeSeries) -> Unit,
    val markRead: (HomeSeries) -> Unit,
)

/**
 * The pages of the series being read. Home goes to the first when another was read last, and on a tap on its tab.
 */
@Composable
private fun rememberHomePager(content: HomeContent, scroll: ScrollState): PagerState {
    val pager = rememberPagerState { content.reading.size }
    val scope = rememberCoroutineScope()
    // Another series read last: Home goes to it. Otherwise the one swiped to stays, wherever it moves in the list
    val first = content.reading.firstOrNull()?.mangaId
    var lastFirst by rememberSaveable { mutableStateOf(first) }
    SideEffect {
        if (first != lastFirst) {
            lastFirst = first
            if (first != null) pager.requestScrollToPage(0)
        }
    }
    ResultEffect<Unit>(resultKey = HomeRoute.reselectEventKey) {
        scope.launch { scroll.animateScrollTo(0) }
        if (content.reading.isNotEmpty()) scope.launch { pager.animateScrollToPage(0) }
    }
    return pager
}

@Composable
private fun HomePage(
    content: HomeContent,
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
    val pager = rememberHomePager(content, scroll)
    val look = appLook
    val words = LocalHomeWords.current
    val tray = rememberTryNextTray(
        row = tryNext.orEmpty(),
        scroll = scroll,
        bar = padding.calculateBottomPadding(),
        onOpenPage = tryNextActions.open,
    )
    LaunchedEffect(added) { added.collect { if (it.id != tray.openId) onAdded() } }
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .onPlaced { words?.page = it }
            .coverTaps(tray.taps, { it < tray.rowFoot - scroll.value }, tray::openPage),
    ) {
        val width = maxWidth
        val top = padding.calculateTopPadding()
        val height = maxHeight - padding.calculateBottomPadding() - hiddenNavigationBar()
        val edge = if (width >= 600.dp && width > height) PictureEdge.END else PictureEdge.FOOT
        var pictureHeight by remember { mutableIntStateOf(0) }
        SeriesPullRefresh(
            refreshing = false,
            enabled = true,
            onRefresh = onUpdate,
            indicatorPadding = PaddingValues(top = top),
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(scroll)
                    .padding(bottom = padding.calculateBottomPadding() + 24.dp),
            ) {
                if (content.reading.isEmpty()) {
                    Spacer(Modifier.height(top + if (words != null) HEADER else 0.dp))
                } else {
                    // Its room is kept until the row is there, so the picture stays as it is
                    val under = if (tryNext?.isEmpty() == true) 0.dp else TRY_NEXT_HEIGHT
                    Hero(content.reading, pager, edge, height, under, top, actions) {
                        pictureHeight = it
                        words?.besideFoot = it
                    }
                }
                if (!tryNext.isNullOrEmpty()) TryNextRow(tryNext, tray, tryNextActions)
            }
        }
        ClockVeil(top, lookColors.bg, { scroll.value.toFloat() }) {
            if (content.reading.isEmpty()) 0f else pictureHeight - look.pictureCut(edge, width).toPx()
        }
    }
}

/** The picture with the series' name, Continue, Home's words and the covers of the others at its [edge]. */
@Composable
private fun Hero(
    series: List<HomeSeries>,
    pager: PagerState,
    edge: PictureEdge,
    height: Dp,
    under: Dp,
    top: Dp,
    actions: HomeActions,
    onPictureHeight: (Int) -> Unit,
) {
    val item = series.getOrNull(pager.targetPage) ?: series.first()
    val cover = movingCoverColors(item.cover)
    val frame = remember { PictureFrame() }
    val look = appLook
    PictureAndRest(
        edge = edge,
        height = height,
        under = under,
        top = top,
        picture = {
            Pictures(
                series = series,
                pager = pager,
                frame = frame,
                actions = actions,
                modifier = Modifier
                    .fillMaxSize()
                    .onSizeChanged { onPictureHeight(it.height) }
                    .then(look.pictureEdge(edge, item.share?.toFloat() ?: 0f, cover.container)),
            )
        },
    ) {
        HeroName(item, series, actions)
        if (!item.isUpToDate) {
            val getSource = rememberGetSource(item)
            val label =
                stringResource(
                    if (getSource ==
                        null
                    ) {
                        MR.strings.neiro_home_continue
                    } else {
                        MR.strings.neiro_sources_get_one
                    },
                )
            val number =
                item.chapterNumber.takeIf { it >= 0 && getSource == null }?.let { formatChapterNumber(it) }
            look.mainButton(
                MainButton(
                    label = label,
                    number = number,
                    together = number?.let { stringResource(MR.strings.neiro_home_continue_numbered, it) } ?: label,
                    container = cover.container,
                    content = cover.content,
                    onClick = getSource?.get
                        ?: { actions.read(item, item.page?.file?.let(PageImages::get), frame.rect) },
                    enabled = getSource?.running != true,
                ),
                Modifier.padding(top = 12.dp),
            )
        }
        HomeWordsSlot(Modifier.padding(top = 8.dp))
        if (series.size > 1) CoverStrip(series, pager, actions)
    }
}

/**
 * The [picture] at the top of the screen, whose status bar is [top] high, as high as [rest] under it leaves it of
 * [height], so both show without scrolling where the screen allows, and [under] too while the picture keeps a third of
 * it. On its side, [rest] stands beside its foot; the picture leaves room for what follows, or takes all of
 * the [height] when it [fills] it.
 */
@Composable
internal fun PictureAndRest(
    edge: PictureEdge,
    height: Dp,
    under: Dp,
    top: Dp,
    modifier: Modifier = Modifier,
    fills: Boolean = false,
    picture: @Composable () -> Unit,
    rest: @Composable () -> Unit,
) {
    Layout(
        content = {
            Box { picture() }
            Column { rest() }
        },
        modifier = modifier,
    ) { (pictures, column), constraints ->
        val width = constraints.maxWidth
        val beside = edge == PictureEdge.END
        val wide = if (beside) (width * 0.52f).roundToInt() else width
        val text = column.measure(Constraints.fixedWidth(if (beside) width - wide else width))
        val high = if (beside) {
            val least = (if (fills) height else top + (height - top - 48.dp).coerceIn(200.dp, 560.dp)).roundToPx()
            maxOf(least, top.roundToPx() + text.height)
        } else {
            // Clear of the bar
            val free = (height - 8.dp).roundToPx() - text.height
            (free - under.roundToPx())
                .coerceAtLeast(minOf(free, (height * 0.36f).roundToPx()))
                .coerceAtMost(min(height * 0.7f, top + width.toDp() * 1.4f).roundToPx())
                .coerceAtLeast((height * 0.26f).roundToPx())
        }
        val shown = pictures.measure(Constraints.fixed(wide, high))
        layout(width, if (beside) high else high + text.height) {
            shown.placeRelative(0, 0)
            text.placeRelative(width - text.width, if (beside) high - text.height else high)
        }
    }
}

/** The name and the chapter of [item], as high as the highest of the [series]: the picture keeps its height. */
@Composable
private fun HeroName(item: HomeSeries, series: List<HomeSeries>, actions: HomeActions) {
    Row(Modifier.padding(start = appLook.margin, end = appLook.margin - 12.dp, top = 12.dp)) {
        Box(Modifier.weight(1f)) {
            series.forEach { other -> key(other.mangaId) { NameAndChapter(other, Modifier.onlyMeasured()) } }
            AnimatedContent(
                targetState = item,
                transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(100)) },
                contentKey = { it.mangaId },
                label = "homeSeries",
            ) { NameAndChapter(it) }
        }
        HomeMenuBox(menuOf(item, actions)) { openMenu ->
            IconButton(onClick = openMenu) {
                Icon(
                    MaterialSymbols.Rounded.MoreVert,
                    contentDescription = stringResource(MR.strings.action_menu_overflow_description),
                )
            }
        }
    }
}

@Composable
private fun NameAndChapter(series: HomeSeries, modifier: Modifier = Modifier) {
    Column(modifier) {
        appLook.title(series.title, Modifier)
        SmallText(
            chapterLine(series),
            lookColors.mid,
            MaterialTheme.typography.bodyMedium,
            Modifier.padding(top = 2.dp),
        )
    }
}

/** Takes its room without showing. */
private fun Modifier.onlyMeasured(): Modifier = clearAndSetSemantics {}.layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    layout(placeable.width, placeable.height) {}
}

/** The covers of what is being read, with the look's mark at the one above, which moves along as that is swiped. */
@Composable
private fun CoverStrip(series: List<HomeSeries>, pager: PagerState, actions: HomeActions) {
    val look = appLook
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    val current = pager.targetPage
    val step = SMALL_COVER + look.gap
    LaunchedEffect(current) {
        val middle = with(density) { (look.margin + step * current + SMALL_COVER / 2).toPx() }
        scroll.animateScrollTo((middle - scroll.viewportSize / 2).toInt().coerceAtLeast(0))
    }
    val mark = look.stripMark {
        val left = (look.margin + step * (pager.currentPage + pager.currentPageOffsetFraction)).toPx() - scroll.value
        ComposeRect(Offset(left, 0f), Size(SMALL_COVER.toPx(), SMALL_COVER.toPx() / MangaCover.Book.ratio))
    }
    Row(
        modifier = Modifier
            .padding(top = 16.dp)
            .fillMaxWidth()
            .clipToBounds()
            .then(mark)
            .keepHorizontalSwipes(scroll)
            .horizontalScroll(scroll)
            .padding(start = look.margin, end = look.margin, bottom = look.stripFoot),
        horizontalArrangement = Arrangement.spacedBy(look.gap),
    ) {
        series.forEachIndexed { index, item ->
            key(item.mangaId) {
                HomeMenuBox(menuOf(item, actions)) { openMenu ->
                    look.cover(
                        item.cover,
                        item.title,
                        Modifier
                            .width(SMALL_COVER)
                            .then(if (item.isNew) newDot() else Modifier)
                            .semantics { selected = index == current }
                            .seriesClick(item.title, null, openMenu) {
                                scope.launch { pager.animateScrollToPage(index) }
                            },
                    )
                }
            }
        }
    }
}

@Composable
private fun SmallText(text: String, color: Color, style: TextStyle, modifier: Modifier = Modifier) = Text(
    text = text,
    modifier = modifier,
    color = color,
    style = appLook.fitted(style, text),
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
)

/** Where the pictures are in the window. */
@Stable
private class PictureFrame {
    var rect: Rect? = null
}

@Composable
private fun Pictures(
    series: List<HomeSeries>,
    pager: PagerState,
    frame: PictureFrame,
    actions: HomeActions,
    modifier: Modifier,
) {
    // Another series read last takes the first place: the picture that was on screen fades out over it
    val shown = remember { ShownSeries() }
    val first = series.firstOrNull()?.mangaId
    val leaving = remember(first) { shown.series?.takeIf { it.mangaId != first }?.let(::Leaving) }
    val current = series.getOrNull(pager.currentPage)
    SideEffect { shown.series = current }
    if (leaving != null) LaunchedEffect(leaving) { leaving.alpha.animateTo(0f, tween(PICTURE_FADE)) }
    Box(
        modifier
            .onGloballyPositioned {
                val at = it.positionInWindow()
                frame.rect = Rect(
                    at.x.roundToInt(),
                    at.y.roundToInt(),
                    at.x.roundToInt() + it.size.width,
                    at.y.roundToInt() + it.size.height,
                )
            },
    ) {
        HorizontalPager(
            state = pager,
            modifier = Modifier
                .fillMaxSize()
                .then(if (series.size > 1) Modifier.keepHorizontalSwipes() else Modifier),
            beyondViewportPageCount = 1,
            key = { series.getOrNull(it)?.mangaId ?: it },
        ) { page ->
            val item = series.getOrNull(page) ?: return@HorizontalPager
            val label = stringResource(MR.strings.neiro_home_continue).takeUnless { item.isUpToDate }
            HomeMenuBox(menuOf(item, actions), Modifier.fillMaxSize()) { openMenu ->
                HeroPicture(
                    item,
                    Modifier
                        .fillMaxSize()
                        .seriesClick(item.title, label, openMenu) {
                            actions.read(item, item.page?.file?.let(PageImages::get), frame.rect)
                        },
                )
            }
        }
        if (leaving != null && leaving.alpha.value > 0f) {
            HeroPicture(leaving.series, Modifier.fillMaxSize().graphicsLayer { alpha = leaving.alpha.value })
        }
    }
}

/** The series whose picture was on screen last. */
private class ShownSeries {
    var series: HomeSeries? = null
}

@Stable
private class Leaving(val series: HomeSeries) {
    val alpha = Animatable(1f)
}

/** The page [series] was left on, or its banner, or its cover, filling the space. Another one fades in over it. */
@Composable
private fun HeroPicture(series: HomeSeries, modifier: Modifier) {
    val file = series.page?.file
    // Read when it isn't in memory
    val loaded by produceState<Loaded?>(null, file) {
        value = file?.let { Loaded(it, PageImages.load(it)) }
    }
    val image = file?.let { PageImages.get(it) ?: loaded?.takeIf { read -> read.file == it }?.image }
    val banner = rememberBanner(series.cover.sourceId, series.banner)
    val shown = when {
        image != null -> Shown.Page(file, image, series.page.crop)
        file != null && loaded?.file != file -> null
        banner != null -> Shown.Wide(banner)
        else -> Shown.Cover
    }
    // Another one fades in over the one before, which stays under it until then: no dip in between
    val layers = remember { mutableStateListOf<Layer>().apply { if (shown != null) add(Layer(shown, Animatable(1f))) } }
    LaunchedEffect(shown) {
        if (shown == null || layers.lastOrNull()?.picture == shown) return@LaunchedEffect
        val layer = Layer(shown, Animatable(if (layers.isEmpty()) 1f else 0f))
        layers += layer
        layer.alpha.animateTo(1f, tween(PICTURE_FADE))
        layers.removeAll { it !== layer }
    }
    Box(modifier) {
        layers.forEach { layer ->
            key(layer) {
                Box(Modifier.fillMaxSize().graphicsLayer { alpha = layer.alpha.value }) {
                    ShownPicture(series, layer.picture)
                }
            }
        }
    }
}

private class Layer(val picture: Shown, val alpha: Animatable<Float, AnimationVector1D>)

@Composable
private fun ShownPicture(series: HomeSeries, picture: Shown) {
    when (picture) {
        is Shown.Page -> KeptPicture(picture.image, picture.crop, Modifier.fillMaxSize())
        is Shown.Wide -> BannerPicture(picture.banner, Modifier.fillMaxSize())
        Shown.Cover -> AsyncImage(
            model = series.cover,
            contentDescription = null,
            modifier = Modifier.fillMaxSize().background(lookColors.ink.copy(alpha = 0.08f)),
            contentScale = ContentScale.Crop,
            alignment = UPPER_PART,
        )
    }
}

/** What a hero's picture is. */
private sealed interface Shown {
    data object Cover : Shown
    data class Wide(val banner: Banner) : Shown
    data class Page(val file: File, val image: Bitmap, val crop: PageCrop) : Shown
}

private class Loaded(val file: File, val image: Bitmap?)

private fun menuOf(series: HomeSeries, actions: HomeActions): List<HomeMenuItem> = listOfNotNull(
    HomeMenuItem(MR.strings.action_show_manga, MaterialSymbols.Rounded.Book) { actions.openSeries(series) },
    HomeMenuItem(MR.strings.action_mark_as_read, MaterialSymbols.Rounded.DoneAll) { actions.markRead(series) }
        .takeUnless { series.isUpToDate },
    HomeMenuItem(MR.strings.neiro_home_hide, MaterialSymbols.RoundedFilled.VisibilityOff) { actions.hide(series) },
)

/** Says a chapter is new, at the top of a cover's end. */
@Composable
private fun newDot(): Modifier {
    val colors = lookColors
    val description = stringResource(MR.strings.neiro_home_word_new)
    return Modifier.semantics { stateDescription = description }.drawWithContent {
        drawContent()
        // Clear of the mark round the cover shown
        val inset = 13.dp.toPx()
        val x = if (layoutDirection == LayoutDirection.Ltr) size.width - inset else inset
        drawCircle(colors.bg, 7.dp.toPx(), Offset(x, inset))
        drawCircle(colors.accent, 5.dp.toPx(), Offset(x, inset))
    }
}

/** The chapter, and how much of it is read when that's known, or that no more came after it. */
@Composable
private fun chapterLine(series: HomeSeries): String {
    val chapter = if (series.chapterNumber >= 0) {
        stringResource(MR.strings.display_mode_chapter, formatChapterNumber(series.chapterNumber))
    } else {
        series.chapterName
    }
    if (series.isUpToDate) return "$chapter · ${stringResource(MR.strings.neiro_story_up_to_date)}"
    val percent = series.share?.let { (it * 100).roundToInt() }?.takeIf { it in 1..99 } ?: return chapter
    return "$chapter · $percent%"
}

private const val PICTURE_FADE = 220
private val SMALL_COVER = 64.dp

/** What Home's screen needs of the app. */
@ContributesTo(AppScope::class)
interface HomeUiGraph {
    val homeData: HomeData
    val tryNext: TryNext
    val notInterested: NotInterested
    val addSeries: AddSeries
    val getChapter: GetChapter
    val setReadStatus: SetReadStatus
}
