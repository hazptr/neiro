package neiro.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.rememberLifecycleOwner
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.result.LocalResultEventBus
import androidx.navigation3.runtime.result.ResultEffect
import eu.kanade.tachiyomi.ui.browse.BrowseShowExtensionsEvent
import eu.kanade.tachiyomi.ui.browse.BrowseTab
import eu.kanade.tachiyomi.ui.download.DownloadQueueScreen
import eu.kanade.tachiyomi.ui.history.HistoryTab
import eu.kanade.tachiyomi.ui.home.DownloadsRoute
import eu.kanade.tachiyomi.ui.home.HomeRoute
import eu.kanade.tachiyomi.ui.home.ShowBottomNavEvent
import eu.kanade.tachiyomi.ui.home.TabEvent
import eu.kanade.tachiyomi.ui.home.TopLevelRoute
import eu.kanade.tachiyomi.ui.library.LibrarySearchEvent
import eu.kanade.tachiyomi.ui.library.LibraryTab
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.ui.more.MoreTab
import eu.kanade.tachiyomi.ui.updates.UpdatesTab
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import mihon.app.di.appGraph
import mihon.core.metro.metroGraph
import mihon.core.navigation.DownloadQueueRoute
import mihon.core.navigation.LocalNavigator
import mihon.core.navigation.MangaRoute
import mihon.core.navigation.Navigator
import neiro.discover.DiscoverGraph
import neiro.library.AllViewsSheet
import neiro.library.LibraryAhead
import neiro.library.LocalViewsAtSide
import neiro.library.rememberSideTree
import neiro.library.rememberViewUnlocker
import neiro.look.BarMetrics
import neiro.look.BarScroll
import neiro.look.LocalBarScroll
import neiro.look.LocalPaneWidth
import neiro.look.LocalTabFill
import neiro.look.LocalTabSeen
import neiro.look.LookBar
import neiro.look.TabBar
import neiro.look.TabFill
import neiro.look.TabMark
import neiro.look.Widths
import neiro.look.appLook
import neiro.look.line.EdgedPane
import neiro.look.lookColors
import neiro.look.lookMotion
import neiro.look.wholeWindow
import neiro.look.windowWidth
import neiro.selection.LocalTabsPlace
import neiro.selection.TabsPlace
import neiro.selection.rememberPicking
import neiro.selection.untouched
import neiro.settings.hasNewSettings
import neiro.setup.Need
import neiro.setup.NeedLineOverTabs
import neiro.setup.Restore
import neiro.setup.RestoreStage
import neiro.setup.Setup
import neiro.setup.SetupFirst
import neiro.setup.SetupGraph
import neiro.setup.SetupStage
import neiro.setup.SetupWays
import neiro.setup.currentNeeds
import neiro.setup.needLineHeight
import neiro.ui.LocalFloatingBarInsets
import neiro.ui.MessagesOver
import neiro.updates.NewChapters
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.util.collectAsState
import kotlin.math.abs
import kotlin.math.sign

/**
 * The home screen in Neiro's layout, always: Home, Library, Browse and More at the foot, or the tabs the user put there
 * ([HomeTabs]), or at the side of a wide window when that is set. Returns true; Mihon's layout after the call isn't used. [tabNavigator] is
 * Mihon's tab stack, which also holds Home's lists.
 * The tabs' requests to hide the bar (selection mode) and to switch tabs come here, not to Mihon's handlers after the
 * call.
 */
@Composable
fun neiroHome(tabNavigator: Navigator): Boolean {
    val context = LocalContext.current
    val preferences = HomePreferences.instance
    val saved by preferences.tabs.collectAsState()
    val current = tabNavigator.current as TopLevelRoute
    // The splash waits for the start tab to load; these load nothing and never say so
    if (current == TopLevelRoute.More || current == DownloadsRoute) {
        LaunchedEffect(Unit) { (context as? MainActivity)?.ready = true }
    }
    val bar = remember(saved) { HomeTabs.parse(saved) }
    val setup = remember { Setup.instance }
    val stage = setup.stage.collectAsStateWithLifecycle().value ?: return true
    val opensOn by preferences.opensOn.collectAsState()
    if (stage == SetupStage.FIRST) {
        // A backup brings its own
        LaunchedEffect(opensOn, bar) { tabNavigator.restart(HomeTabs.start(opensOn, bar)) }
    }
    // Also under the page of a restore, which offers them too
    LaunchedEffect(Unit) { context.metroGraph<SetupGraph>().missingSources.goOn() }
    // Its page is over the app; what the app draws would only be done again with each part of the backup
    if (remember { Restore.instance }.stage.collectAsStateWithLifecycle().value != RestoreStage.NONE) return true
    Box {
        if (stage != SetupStage.FIRST) {
            SetupWays(isOn = stage == SetupStage.UPDATED, tabNavigator) { SetUpHome(tabNavigator, bar) }
        }
        // Off the app, which is under it
        AnimatedVisibility(
            visible = stage == SetupStage.FIRST,
            enter = EnterTransition.None,
            exit = slideOutVertically(tween(420, easing = FastOutSlowInEasing)) { -it },
        ) {
            SetupFirst(
                onStart = { withSeries ->
                    // An empty Home has nothing for them
                    if (!withSeries) tabNavigator.replaceAll(TopLevelRoute.Browse)
                    setup.finish()
                },
            )
        }
    }
    return true
}

/** The app itself, once it is set up. */
@Composable
private fun SetUpHome(tabNavigator: Navigator, bar: List<TopLevelRoute>) {
    val context = LocalContext.current
    val current = tabNavigator.current as TopLevelRoute
    val place = HomeTabs.placeOf(current, bar)
    LaunchedEffect(Unit) { context.metroGraph<DiscoverGraph>().discoverFill.start() }
    FirstToBrowse(tabNavigator, bar)
    TabEvents(tabNavigator, bar)
    // Back closes the series beside them first
    val beside = LocalBeside.current?.open != null
    // Still here for a moment after a page has opened over it
    val isInFront = LocalNavigator.current.previous == null
    BackHandler(enabled = tabNavigator.canPop && !beside && isInFront) {
        // From one of Home's lists to Reading first
        if (place != current) tabNavigator.replaceAll(HomeRoute) else tabNavigator.pop()
    }
    LibraryAhead()
    val needs = currentNeeds()
    val isAtSeries = place == HomeRoute || place == TopLevelRoute.Library
    // Whichever tab shows, or the bar is drawn again once it has them
    val chapters = newChapters()
    CompositionLocalProvider(LocalCurrentTab provides remember(tabNavigator) { { tabNavigator.current } }) {
        HomeLayout(
            tabNavigator,
            // A tab that isn't in the bar is, while it's open
            tabs = if (place in bar) bar else bar + place,
            words = remember(bar) { HomeTabs.words(bar) },
            mark = { tab ->
                when (tab) {
                    // What's new is said on Home itself while that shows
                    HomeRoute if place != HomeRoute && TopLevelRoute.Updates !in bar -> chapters

                    TopLevelRoute.Updates -> chapters

                    TopLevelRoute.Browse ->
                        extensionUpdates() ?: TabMark().takeIf { needs.any { need -> need.isAboutSources } }

                    DownloadsRoute -> TabMark().takeIf { needs.any { need -> need.stopsDownloads } }

                    // Not for trackers and old music, which they may leave as they are
                    TopLevelRoute.More if needs.any {
                        it.isAboutStorage && it !is Need.OldMusic && !(it.stopsDownloads && DownloadsRoute in bar)
                    } ||
                        hasNewSettings() -> TabMark()

                    else -> null
                }
            },
            // New says itself how far an update is
            need = needs.firstOrNull {
                when (it) {
                    is Need.Updating -> current != TopLevelRoute.Updates

                    // Asked on Home, or wherever they are without one
                    Need.Tracking -> place == HomeRoute || HomeRoute !in bar

                    is Need.LoggedOut, is Need.Unlinked -> !it.isPutOff && isAtSeries

                    // Browse says it itself
                    else -> it.isNow || (it.isAboutSources && !it.isPutOff && isAtSeries)
                }
            },
        )
    }
}

/** With nothing to read and nowhere to get it from the app opens on Browse, whatever it is set to open on. */
@Composable
private fun FirstToBrowse(tabNavigator: Navigator, bar: List<TopLevelRoute>) {
    val context = LocalContext.current
    val opensOn by HomePreferences.instance.opensOn.collectAsState()
    var hasLooked by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (hasLooked) return@LaunchedEffect
        val isEmpty = Setup.instance.isEmpty.filterNotNull().first() &&
            context.metroGraph<SetupGraph>().missingSources.hasSources.first().not()
        // He may have gone elsewhere meanwhile, or a shortcut has
        if (isEmpty && tabNavigator.current == HomeTabs.start(opensOn, bar)) {
            tabNavigator.replaceAll(TopLevelRoute.Browse)
        }
        hasLooked = true
    }
}

/** The page of the series [id] a notification or shortcut names, or null when it is gone: the page can't open without. */
internal suspend fun linkedSeries(id: Long, getManga: GetManga): MangaRoute? =
    getManga.await(id)?.let { MangaRoute(id) }

/** Mihon's handling of `TabEvent`, which its home screen does after the point Neiro's layout returns from. */
@Composable
private fun TabEvents(tabNavigator: Navigator, bar: List<TopLevelRoute>) {
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    val resultEventBus = LocalResultEventBus.current
    // The effect starts over at its first event, which would drop a series still being looked up
    val scope = rememberCoroutineScope()
    ResultEffect<TabEvent> {
        val route = when (it) {
            is TabEvent.Library -> {
                if (it.query != null) resultEventBus.sendResult(LibrarySearchEvent(it.query))
                TopLevelRoute.Library
            }

            TabEvent.Updates -> TopLevelRoute.Updates

            TabEvent.History -> TopLevelRoute.History

            is TabEvent.Browse -> {
                if (it.toExtensions) resultEventBus.sendResult(BrowseShowExtensionsEvent)
                TopLevelRoute.Browse
            }

            is TabEvent.More -> if (it.toDownloads && DownloadsRoute in bar) DownloadsRoute else TopLevelRoute.More
        }
        tabNavigator.replaceAll(route)

        if (it is TabEvent.Library && it.mangaIdToOpen != null) {
            scope.launch {
                val series = linkedSeries(it.mangaIdToOpen, context.metroGraph<HomeGraph>().getManga)
                if (series != null) navigator.push(series) else context.toast(MR.strings.neiro_series_not_found)
            }
        }
        if (it is TabEvent.More && it.toDownloads && route == TopLevelRoute.More) {
            navigator.push(DownloadQueueRoute)
        }
    }
}

/** Mihon's tab contents, as its home screen's entry provider draws them, and Neiro's Home. */
@Composable
private fun TabContent(tab: TopLevelRoute) {
    when (tab) {
        TopLevelRoute.Library -> LibraryTab()
        TopLevelRoute.Updates -> UpdatesTab()
        TopLevelRoute.History -> HistoryTab()
        TopLevelRoute.Browse -> BrowseTab()
        TopLevelRoute.More -> MoreTab()
        HomeRoute -> HomeTab()
        DownloadsRoute -> DownloadQueueScreen()
    }
}

/** What the home screen's current tab is, null elsewhere. */
internal val LocalCurrentTab = compositionLocalOf<(() -> NavKey)?> { null }

@Composable
internal fun HomeLayout(
    tabNavigator: Navigator,
    tabs: List<TopLevelRoute>,
    words: List<TopLevelRoute>,
    mark: @Composable (TopLevelRoute) -> TabMark?,
    /** What runs, over the bar. */
    need: Need?,
    content: @Composable (TopLevelRoute) -> Unit = { TabContent(it) },
) {
    val resultEventBus = LocalResultEventBus.current
    val preferences = HomePreferences.instance
    val swipe by preferences.swipeTabs.collectAsState()
    val barSize by preferences.tabBarSize.collectAsState()
    val named by preferences.tabBarLabels.collectAsState()

    // Home's lists are pages of their own, so one swipe goes through them and on to the tabs
    val pages = remember(tabs, words) { tabs.flatMap { if (it == HomeRoute) words else listOf(it) } }
    val currentIndex = pages.indexOf(tabNavigator.current).coerceAtLeast(0)
    val pagerState = rememberPagerState(initialPage = currentIndex) { pages.size }
    val turn = remember(pagerState) { TabTurn(pagerState) }
    FollowTab(tabNavigator, pages, words, currentIndex, pagerState, turn)

    val bars = rememberSaveable(saver = HomeBars.Saver) { HomeBars() }
    val latestPages by rememberUpdatedState(pages)
    LaunchedEffect(bars, pagerState) {
        // The page left keeps its bars as they are
        snapshotFlow { if (turn.left == null) latestPages.getOrNull(pagerState.settledPage) else null }
            .filterNotNull()
            .collect(bars::show)
    }
    val between = remember(bars, pagerState) {
        { part: BarScroll.() -> Float ->
            bars.between(latestPages, pagerState.currentPage + pagerState.currentPageOffsetFraction, part)
        }
    }
    // A tab asks to hide the bar while it selects items (selection mode); swiping stops then too
    var selectingOn by remember { mutableStateOf<TopLevelRoute?>(null) }
    val selecting = selectingOn != null && selectingOn == tabNavigator.current
    // It leaves from where it is, and comes back whole
    var goneBefore by remember { mutableFloatStateOf(0f) }
    ResultEffect<ShowBottomNavEvent> {
        if (!it.visible && !selecting) goneBefore = between(BarScroll::footGone)
        selectingOn = if (it.visible) null else tabNavigator.current as TopLevelRoute
    }
    val quiet = rememberQuiet(pages, pagerState, turn, isBusy = selecting)
    val picking = rememberPicking(selecting)
    val footGone = { if (selecting) goneBefore else between(BarScroll::footGone) }

    val shownPage = pages.getOrElse(pagerState.currentPage) { pages[currentIndex] }
    val selectedTab = if (shownPage in words) HomeRoute else shownPage
    val goTo = { tab: TopLevelRoute -> if (tab != tabNavigator.current) tabNavigator.replaceAll(tab) }
    val again = { tab: TopLevelRoute -> resultEventBus.sendResult(resultKey = tab.reselectEventKey, result = Unit) }
    val onTab = { tab: TopLevelRoute -> if (tab != tabNavigator.current) goTo(tab) else again(tab) }
    var categoriesOpen by rememberSaveable { mutableStateOf(false) }
    if (categoriesOpen) AllViewsSheet { categoriesOpen = false }
    val unlocker = rememberViewUnlocker()
    val holds = rememberTabHolds(
        onTab = onTab,
        onCategories = {
            goTo(TopLevelRoute.Library)
            unlocker.holdLibrary { categoriesOpen = true }
        },
        onSearch = {
            goTo(TopLevelRoute.Browse)
            again(TopLevelRoute.Browse)
        },
    )

    // Read at layout time, so the bar sliding away relayouts the tabs without recomposing them
    val barHeight = remember { mutableIntStateOf(0) }
    // What can be done with what is picked is as high, so nothing in the page moves
    val barInsets = remember { FloatingBarInsets { barHeight.intValue } }
    // The series has the window's end
    val beside = LocalBeside.current?.open != null
    val window = wholeWindow()
    val isWide = window.width >= Widths.WIDE
    val atSide = preferences.tabsAtSide.collectAsState().value && isWide
    val navigationBar = footInsets().getBottom(LocalDensity.current)
    // What runs stays, on the ground of the phone's own bar
    val way by rememberUpdatedState {
        when {
            atSide -> 0
            need != null -> barHeight.intValue - needLineHeight.intValue - navigationBar
            else -> barHeight.intValue
        }.coerceAtLeast(0)
    }
    SideEffect { bars.way = { way() } }
    MessagesOver {
        when {
            footGone() >= 1f && !selecting -> barHeight.intValue - way()
            else -> barHeight.intValue
        }
    }
    val stays = barsStay() || selecting
    val swiped = {
        swipedTo(pagerState.currentPage, pagerState.currentPageOffsetFraction) { page ->
            pages.getOrNull(page)?.let { tabs.indexOf(if (it in words) HomeRoute else it) }
        }
    }
    val metrics = barMetrics(barSize)
    val tabStyle = appLook.barStyle(metrics)
    val latestGone by rememberUpdatedState(footGone)
    val tabsPlace = remember(tabStyle, atSide) {
        if (atSide) return@remember null
        TabsPlace(tabStyle, height = { barHeight.intValue - needLineHeight.intValue }, gone = { latestGone() })
    }
    val bar =
        LookBar(
            tabs, HomeTabs::title,
            tabs.indexOf(
                selectedTab,
            ),
            swiped, mark, metrics, named, onTab, holds, picking::value,
        )
    val categories by preferences.sideCategories.collectAsState()
    val inBar = atSide && categories != SideCategories.HEADER
    // Without categories there is only All, which Library is
    val sideTree = if (inBar && TopLevelRoute.Library in tabs && hasSideViews(window.height, tabs.size)) {
        rememberSideTree().takeIf { it.nodes.size != 1 }
    } else {
        null
    }
    val sideWidth = if (atSide) sideWidth(bar, sideTree != null) else 0.dp
    val cutout = WindowInsets.displayCutout
        .exclude(if (atSide) stripInsets() else WindowInsets(0))
        .exclude(if (beside) WindowInsets.displayCutout.only(WindowInsetsSides.End) else WindowInsets(0))
    val paneWidth = windowWidth()
    val shownPages: @Composable () -> Unit = {
        val homeWords = rememberHomeWords()
        Box(Modifier.fillMaxSize()) {
            TabPager(
                pages,
                pagerState,
                turn,
                quiet,
                userScrollEnabled = swipe && !selecting,
            ) { tab ->
                CompositionLocalProvider(
                    LocalFloatingBarInsets provides barInsets,
                    LocalTabsPlace provides tabsPlace,
                    LocalViewsAtSide provides (sideTree != null),
                    LocalPaneWidth provides if (atSide) paneWidth - sideWidth else LocalPaneWidth.current,
                    LocalHomeWords provides homeWords.takeIf { words.size > 1 && tab in words },
                    LocalBarScroll provides bars.of(tab),
                ) {
                    bars.of(tab).Settle(stays)
                    Box(bars.of(tab).list) {
                        if (tab != HomeRoute && tab in words) HomeList { content(tab) } else content(tab)
                    }
                }
            }
            if (words.size > 1 && HomeRoute in tabs) {
                val first = pages.indexOf(HomeRoute)
                val at = { pagerState.currentPage + pagerState.currentPageOffsetFraction - first }
                val position = { turn.wordsAt(at(), words) }
                HomeWordsRow(
                    words = homeWords,
                    pages = words,
                    selected = (pagerState.currentPage - first).takeIf { it in words.indices || turn.left !in words }
                        ?: words.indexOf(turn.left),
                    position = position,
                    mark = { turn.markAt(at(), words) },
                    seen = { turn.wordsSeen(at(), words) },
                    cutout = cutout,
                    newCount = newCount(),
                    reading = bars.of(HomeRoute),
                    gone = { bars.between(words, position(), BarScroll::headerGone) },
                    // Only Reading does something when picked again: the lists' tabs go elsewhere then
                    onSelect = { if (it == HomeRoute || it != tabNavigator.current) onTab(it) },
                )
            }
        }
    }

    // The tabs draw under the bar; their Scaffolds keep content clear of it through LocalFloatingBarInsets
    Surface(Modifier.fillMaxSize()) {
        Row(quiet.on) {
            // Its mark may lie over the page
            if (atSide) {
                Box(Modifier.zIndex(1f)) {
                    SideBar(bar, sideTree, atTop = categories == SideCategories.TOP, sideWidth)
                }
            }
            val page = Modifier.weight(1f)
                .then(if (atSide) Modifier.consumeWindowInsets(stripInsets()) else Modifier)
            EdgedPane(start = atSide, end = false, page) {
                shownPages()
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .onSizeChanged { barHeight.intValue = it.height }
                        .graphicsLayer { translationY = footGone() * way() },
                ) {
                    val givesWay = Modifier.untouched(selecting).then(appLook.actionsCover(picking::value))
                    if (!atSide) {
                        PlacedBar(bar, need, isWide, givesWay, footGone)
                    } else if (need != null) {
                        val end = WindowInsets.systemBars.union(WindowInsets.displayCutout)
                            .only(WindowInsetsSides.End + WindowInsetsSides.Bottom)
                        NeedLineOverTabs(need, givesWay.background(lookColors.bg).windowInsetsPadding(end))
                    }
                }
            }
        }
    }
}

/** Keeps [pagerState] on the current tab (taps, opened from elsewhere), and the tab on the page a swipe settles on. */
@Composable
private fun FollowTab(
    tabNavigator: Navigator,
    pages: List<TopLevelRoute>,
    words: List<TopLevelRoute>,
    currentIndex: Int,
    pagerState: PagerState,
    turn: TabTurn,
) {
    val motion = lookMotion
    // The list changes while the effects below run: the user rearranges tabs, a hidden tab is opened and closed
    val latestPages by rememberUpdatedState(pages)
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.drop(1).collect { page ->
            val tab = latestPages.getOrNull(page) ?: return@collect
            if (tab != tabNavigator.current) tabNavigator.replaceAll(tab)
        }
    }
    LaunchedEffect(currentIndex) {
        while (pagerState.settledPage != currentIndex) {
            // A drag in progress takes precedence and cancels the scroll; try again once it ends
            try {
                turn.start(pages.getOrNull(pagerState.currentPage), pages[currentIndex], words)
                pagerState.scrollToPage(currentIndex)
            } catch (e: CancellationException) {
                ensureActive()
                turn.end()
                snapshotFlow { pagerState.isScrollInProgress }.first { !it }
            }
        }
        launch { turn.slideWords(motion) }
        turn.run(pages[currentIndex], motion)
    }
}

/** Where between the tabs a swipe is, [offset] from [page]; null at rest. [tabOf] a page is its tab's place in the bar. */
internal fun swipedTo(page: Int, offset: Float, tabOf: (Int) -> Int?): Float? {
    if (offset == 0f) return null
    val from = tabOf(page) ?: return null
    val to = tabOf(page + offset.sign.toInt()) ?: return null
    return from + (to - from) * abs(offset)
}

/** How long a tab built ahead may take to read what it shows. */
private const val AHEAD_MS = 2_000L

/** How many chapters are new ([NewChapters]), 0 when that isn't to be shown. */
@Composable
private fun newCount(): Int {
    val context = LocalContext.current
    val preferences = remember { context.appGraph.libraryPreferences }
    val show by preferences.newShowUpdatesCount.collectAsState()
    val count by remember { NewChapters.instance.count }.collectAsStateWithLifecycle()
    return if (show) count else 0
}

@Composable
private fun newChapters(): TabMark? {
    val count = newCount()
    return if (count > 0) {
        TabMark(count, pluralStringResource(MR.plurals.notification_chapters_generic, count, count))
    } else {
        null
    }
}

@Composable
private fun extensionUpdates(): TabMark? {
    val context = LocalContext.current
    val count by remember { context.appGraph.sourcePreferences.extensionUpdatesCount }.collectAsState()
    return if (count > 0) {
        TabMark(count, pluralStringResource(MR.plurals.update_check_notification_ext_updates, count, count))
    } else {
        null
    }
}

/**
 * The tabs' pages. One is built when it is first gone to, or before that while nothing else goes on ([Quiet.goesAhead]),
 * and stays while others are shown: at rest, as if the app were in the background, and out of reach. One left with a
 * window open over it is taken off, and built when it is gone to again, as it was.
 */
@Composable
private fun TabPager(
    pages: List<TopLevelRoute>,
    state: PagerState,
    turn: TabTurn,
    quiet: Quiet,
    userScrollEnabled: Boolean,
    content: @Composable (TopLevelRoute) -> Unit,
) {
    val stateHolder = rememberSaveableStateHolder()
    // The page the app opens on, or comes back to from a series, is there at once
    val isShown = remember { booleanArrayOf(false) }
    LaunchedEffect(isShown) {
        withFrameNanos {}
        isShown[0] = true
    }
    val isLowOnMemory = rememberIsLowOnMemory()
    HorizontalPager(
        state = state,
        modifier = Modifier.fillMaxSize().then(turn.on),
        userScrollEnabled = userScrollEnabled,
        beyondViewportPageCount = pages.size,
        key = { pages[it].toString() },
    ) { page ->
        val tab = pages[page]
        val isSeen by remember(turn, tab, page) { derivedStateOf { turn.isSeen(tab, page) } }
        val fill = remember { TabFill(isIn = isSeen && !isShown[0]) }
        TurnsWith(turn, tab, fill)
        var isAhead by remember { mutableStateOf(false) }
        // Also before a series was opened over the tabs
        var wasBuilt by rememberSaveable { mutableStateOf(false) }
        val focus = LocalFocusManager.current
        val window = LocalWindowInfo.current
        val hasFocus = remember { booleanArrayOf(false) }
        LaunchedEffect(fill, isSeen) {
            if (isSeen) {
                wasBuilt = true
                return@LaunchedEffect fill.run()
            }
            // With its keyboard
            if (hasFocus[0]) focus.clearFocus()
            if (!window.isWindowFocused) fill.drop()
            if (fill.isBuilt || !Quiet.goesAhead(tab, wasBuilt, isLowOnMemory)) return@LaunchedEffect
            quiet.then {
                isAhead = true
                wasBuilt = true
                try {
                    fill.run()
                    // What it reads may come later, or not at all
                    val _ = withTimeoutOrNull(AHEAD_MS) { while (!fill.isWhole) withFrameNanos {} }
                } finally {
                    isAhead = false
                }
            }
        }
        val lifecycle = rememberLifecycleOwner(
            when {
                isSeen -> Lifecycle.State.RESUMED
                isAhead -> Lifecycle.State.STARTED
                else -> Lifecycle.State.CREATED
            },
        )
        val isGoing by remember(turn, tab) { derivedStateOf { turn.isGoing(tab) } }
        val place = remember(turn, tab, page) { turn.page(tab, page) }
        Box(place.untouched(isGoing).onFocusChanged { hasFocus[0] = it.hasFocus }.fillMaxSize()) {
            if (!fill.isBuilt) return@Box
            // Goes with what is on it, which is kept that way
            stateHolder.SaveableStateProvider(tab.toString()) {
                CompositionLocalProvider(
                    LocalTabFill provides fill,
                    LocalTabSeen provides isSeen,
                    LocalLifecycleOwner provides lifecycle,
                ) { content(tab) }
            }
        }
    }
}

/**
 * The [bar], clear of the screen's edges, over it what runs, [need]; in a wide window at its start. The tabs fade out
 * under that one as far as they are [gone]; [tabs] goes on them.
 */
@Composable
internal fun PlacedBar(
    bar: LookBar,
    need: Need?,
    isWide: Boolean,
    tabs: Modifier = Modifier,
    gone: () -> Float = { 0f },
) {
    val margin = appLook.margin
    val floats = appLook.barStyle(bar.metrics).floats
    val isClear = floats && need == null
    Column {
        if (need != null) NeedLineOverTabs(need, Modifier.background(lookColors.bg))
        BoxWithConstraints(
            tabs
                .fillMaxWidth()
                // Taps between the tabs stay with the bar, and the page doesn't show under a line
                .then(if (isClear) Modifier else Modifier.background(lookColors.bg).pointerInput(Unit) {})
                // Not the keyboard's: the bar stays under it
                .windowInsetsPadding(footInsets())
                .then(if (need != null) Modifier.graphicsLayer { alpha = 1 - gone() } else Modifier)
                .then(if (floats) Modifier.padding(bottom = margin) else Modifier),
        ) {
            val sides = if (floats) Modifier.padding(horizontal = margin) else Modifier
            val places = Modifier.width(Widths.places(maxWidth, bar.tabs.size, bar.metrics.touch))
            TabBar(bar, if (isWide) places.then(sides) else sides)
        }
    }
}

@Composable
private fun footInsets(): WindowInsets = WindowInsets.navigationBars.union(WindowInsets.displayCutout)
    .only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)

@Composable
private fun stripInsets(): WindowInsets =
    WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Start)

/** The bar's sizes for a [size] picked in the settings. */
@Composable
internal fun barMetrics(size: TabBarSize): BarMetrics = when (size) {
    TabBarSize.DEFAULT -> BarMetrics(24.dp, 48.dp, MaterialTheme.typography.labelLarge)
    TabBarSize.LARGE -> BarMetrics(28.dp, 56.dp, MaterialTheme.typography.titleMedium)
}

/** The tab the home screen opens on and Back ends on. */
@Composable
fun startTab(): TopLevelRoute {
    val preferences = HomePreferences.instance
    val opensOn by preferences.opensOn.collectAsState()
    val tabs by preferences.tabs.collectAsState()
    return HomeTabs.start(opensOn, HomeTabs.parse(tabs))
}

/** [up] for a screen that is also a tab ([DownloadsRoute]), which has nothing above it as one. */
@Composable
fun upUnlessTab(up: () -> Unit): (() -> Unit)? = up.takeIf { LocalCurrentTab.current == null }

/**
 * Whether [tab] is the home screen's current tab, not a neighbour the pager shows during a swipe.
 */
@Composable
fun isCurrentTab(tab: TopLevelRoute): Boolean {
    val current = LocalCurrentTab.current ?: return true
    // Else what asks is composed again with every change of tab, also between two others
    return remember(current, tab) { derivedStateOf { current() == tab } }.value
}

/** Effects for as long as [tab] is the current one ([isCurrentTab]), without composing the tab again for them. */
@Composable
fun WhileCurrentTab(tab: TopLevelRoute, effects: @Composable () -> Unit) {
    if (isCurrentTab(tab)) effects()
}

/** Insets of [bottom] pixels at the bottom edge, read whenever they're asked for. */
private class FloatingBarInsets(private val bottom: () -> Int) : WindowInsets {
    override fun getLeft(density: Density, layoutDirection: LayoutDirection) = 0
    override fun getTop(density: Density) = 0
    override fun getRight(density: Density, layoutDirection: LayoutDirection) = 0
    override fun getBottom(density: Density) = bottom()
}
