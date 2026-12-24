package neiro.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.result.LocalResultEventBus
import androidx.navigation3.runtime.result.ResultEffect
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import mihon.app.di.appGraph
import mihon.core.metro.metroGraph
import mihon.core.navigation.DownloadQueueRoute
import mihon.core.navigation.LocalNavigator
import mihon.core.navigation.MangaRoute
import mihon.core.navigation.Navigator
import mihon.presentation.core.util.isTabletUi
import neiro.discover.DiscoverGraph
import neiro.library.LibraryRail
import neiro.library.LocalLibraryRail
import neiro.look.BarMetrics
import neiro.look.LocalLook
import neiro.look.Look
import neiro.look.LookBar
import neiro.look.TabBar
import neiro.look.appLook
import neiro.look.lookColors
import neiro.look.rememberLookChange
import neiro.settings.newSettingsBadge
import neiro.setup.Need
import neiro.setup.NeedLine
import neiro.setup.Setup
import neiro.setup.SetupFirst
import neiro.setup.SetupGraph
import neiro.setup.SetupStage
import neiro.setup.currentNeeds
import neiro.ui.LocalFloatingBarInsets
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.util.collectAsState

/**
 * The home screen in Neiro's layout, always: Home, Library, Browse and More at the foot, or the tabs the user put there
 * ([HomeTabs]), and on tablets at the side. Returns true; Mihon's layout after the call isn't used. [tabNavigator] is
 * Mihon's tab stack, which also holds Home's lists, [badge] a tab's count badge.
 * The tabs' requests to hide the bar (selection mode) and to switch tabs come here, not to Mihon's handlers after the
 * call.
 */
@Composable
fun neiroHome(
    tabNavigator: Navigator,
    badge: @Composable (TopLevelRoute) -> (@Composable () -> Unit)?,
): Boolean {
    val context = LocalContext.current
    val preferences = remember { context.metroGraph<HomeGraph>().homePreferences }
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
    LaunchedEffect(Unit) { context.metroGraph<SetupGraph>().missingSources.goOn() }
    if (stage == SetupStage.FIRST) {
        // A backup brings its own
        LaunchedEffect(opensOn, bar) { tabNavigator.replaceAll(HomeTabs.start(opensOn, bar)) }
    }
    Box {
        if (stage == SetupStage.DONE) SetUpHome(tabNavigator, bar, badge)
        // Off the app, which is under it
        AnimatedVisibility(
            visible = stage == SetupStage.FIRST,
            enter = EnterTransition.None,
            exit = slideOutVertically(tween(420, easing = FastOutSlowInEasing)) { -it },
        ) {
            SetupFirst(
                places = OpensOn.entries.filter { HomeTabs.placeOf(it.route, bar) in bar },
                opensOn = opensOn,
                onOpensOn = preferences.opensOn::set,
                listsInBar = bar.containsAll(HomeTabs.lists),
                onListsInBar = { preferences.tabs.set(HomeTabs.save(HomeTabs.withLists(bar, it))) },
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
private fun SetUpHome(
    tabNavigator: Navigator,
    bar: List<TopLevelRoute>,
    badge: @Composable (TopLevelRoute) -> (@Composable () -> Unit)?,
) {
    val context = LocalContext.current
    val preferences = remember { context.metroGraph<HomeGraph>().homePreferences }
    val swipe by preferences.swipeTabs.collectAsState()
    val tabBarSize by preferences.tabBarSize.collectAsState()
    val tabBarLabels by preferences.tabBarLabels.collectAsState()
    val tabletUi = isTabletUi()
    val current = tabNavigator.current as TopLevelRoute
    val place = HomeTabs.placeOf(current, bar)
    LaunchedEffect(Unit) { context.metroGraph<DiscoverGraph>().discoverFill.start() }
    TabEvents(tabNavigator, bar)
    BackHandler(enabled = tabNavigator.canPop) {
        // From one of Home's lists to Reading first
        if (place != current) tabNavigator.replaceAll(HomeRoute) else tabNavigator.pop()
    }
    val needs = currentNeeds()
    CompositionLocalProvider(LocalHomeTabNavigator provides tabNavigator) {
        HomeLayout(
            tabNavigator,
            // A tab that isn't in the bar is, while it's open
            tabs = if (place in bar) bar else bar + place,
            place = place,
            words = remember(bar) { HomeTabs.words(bar) },
            badge = { tab ->
                when {
                    // What's new is said on Home itself while that shows
                    tab == HomeRoute && place != HomeRoute && TopLevelRoute.Updates !in bar ->
                        badge(TopLevelRoute.Updates)
                    // One they may leave as it is
                    tab == TopLevelRoute.More && needs.any { it !is Need.LoggedOut } -> {
                        { Badge() }
                    }
                    else -> badge(tab) ?: newSettingsBadge(tab)
                }
            },
            tabletUi = tabletUi,
            // Tablets: the library's views take the rail's Library item, unless the library is hidden (opening it
            // from a tag or shortcut shows it for a while, which mustn't swap the rail and rebuild every tab)
            viewRail = tabletUi && TopLevelRoute.Library in bar,
            swipe = swipe,
            barMetrics = barMetrics(tabBarSize),
            named = tabBarLabels,
            need = needs.firstOrNull { it.isNow },
        )
    }
}

/** The page of the series [id] a notification or shortcut names, or null when it is gone: the page can't open without. */
internal suspend fun linkedSeries(
    id: Long,
    getManga: GetManga,
): MangaRoute? = getManga.await(id)?.let { MangaRoute(id) }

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
            is TabEvent.Browse -> TopLevelRoute.Browse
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

private val LocalHomeTabNavigator = compositionLocalOf<Navigator?> { null }

@Composable
private fun HomeLayout(
    tabNavigator: Navigator,
    tabs: List<TopLevelRoute>,
    place: TopLevelRoute,
    words: List<TopLevelRoute>,
    badge: @Composable (TopLevelRoute) -> (@Composable () -> Unit)?,
    tabletUi: Boolean,
    viewRail: Boolean,
    swipe: Boolean,
    barMetrics: BarMetrics,
    named: Boolean,
    /** What runs, over the bar. */
    need: Need?,
) {
    val resultEventBus = LocalResultEventBus.current

    // A tab asks to hide the bar while it selects items (selection mode); swiping stops then too, also on tablets,
    // where the rail stays
    var selecting by remember { mutableStateOf(false) }
    ResultEffect<ShowBottomNavEvent> { selecting = !it.visible }

    // Home's lists are pages of their own, so one swipe goes through them and on to the tabs
    val pages = remember(tabs, words) { tabs.flatMap { if (it == HomeRoute) words else listOf(it) } }
    val currentIndex = pages.indexOf(tabNavigator.current).coerceAtLeast(0)
    val pagerState = rememberPagerState(initialPage = currentIndex) { pages.size }
    FollowTab(tabNavigator, pages, words, currentIndex, pagerState)

    val shownPage = pages.getOrElse(pagerState.currentPage) { pages[currentIndex] }
    val selectedTab = if (shownPage in words) HomeRoute else shownPage
    val onTab = { tab: TopLevelRoute ->
        if (tab != tabNavigator.current) {
            tabNavigator.replaceAll(tab)
        } else {
            resultEventBus.sendResult(resultKey = tab.reselectEventKey, result = Unit)
        }
    }

    // Read at layout time, so the bar sliding away relayouts the tabs without recomposing them
    val barHeight = remember { mutableIntStateOf(0) }
    val barShown by rememberUpdatedState(!selecting)
    val barInsets = remember { FloatingBarInsets { if (barShown) barHeight.intValue else 0 } }
    val shownPages: @Composable () -> Unit = {
        val homeWords = rememberHomeWords()
        Box(Modifier.fillMaxSize()) {
            TabPager(pages, pagerState, userScrollEnabled = swipe && !selecting) { tab ->
                CompositionLocalProvider(
                    LocalFloatingBarInsets provides barInsets,
                    LocalHomeWords provides homeWords.takeIf { words.size > 1 && tab in words },
                ) {
                    if (tab != HomeRoute && tab in words) HomeList { TabContent(tab) } else TabContent(tab)
                }
            }
            if (words.size > 1 && HomeRoute in tabs) {
                val first = pages.indexOf(HomeRoute)
                HomeWordsRow(
                    words = homeWords,
                    pages = words,
                    selected = pagerState.currentPage - first,
                    position = { pagerState.currentPage + pagerState.currentPageOffsetFraction - first },
                    newCount = newCount(),
                    // Only Reading does something when picked again: the lists' tabs go elsewhere then
                    onSelect = { if (it == HomeRoute || it != tabNavigator.current) onTab(it) },
                )
            }
        }
    }

    val foot: @Composable BoxScope.(@Composable () -> Unit) -> Unit = { bar ->
        AnimatedVisibility(
            visible = !selecting,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .onSizeChanged { barHeight.intValue = it.height },
            enter = slideInVertically { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
        ) {
            bar()
        }
    }

    // The tabs draw under the bar; their Scaffolds keep content clear of it through LocalFloatingBarInsets
    Surface(Modifier.fillMaxSize()) {
        if (tabletUi) {
            Row {
                val tab: @Composable (TopLevelRoute) -> Unit = { tab ->
                    RailTabItem(tab, selected = tab == selectedTab, badge = badge(tab)) { onTab(tab) }
                }
                if (viewRail) {
                    LibraryRail(
                        tabs = tabs.filter { it != TopLevelRoute.Library },
                        libraryShown = selectedTab == TopLevelRoute.Library,
                        onOpenLibrary = {
                            if (place != TopLevelRoute.Library) tabNavigator.replaceAll(TopLevelRoute.Library)
                        },
                        tab = tab,
                    )
                } else {
                    TabRail { tabs.forEach { tab(it) } }
                }
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .consumeWindowInsets(
                            WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Start),
                        ),
                ) {
                    CompositionLocalProvider(LocalLibraryRail provides viewRail) { shownPages() }
                    foot {
                        if (need !=
                            null
                        ) {
                            NeedLine(need, Modifier.background(lookColors.bg).navigationBarsPadding())
                        }
                    }
                }
            }
            return@Surface
        }
        Box {
            shownPages()
            foot {
                val selectedIndex = tabs.indexOf(selectedTab)
                val look = tabLongClick()
                PlacedBar(LookBar(tabs, selectedIndex, badge, barMetrics, named, onTab, look), need)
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
) {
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
                // The words' mark goes along from one of them to another
                if (pages.getOrNull(pagerState.settledPage) in words && pages[currentIndex] in words) {
                    pagerState.animateScrollToPage(currentIndex)
                } else {
                    pagerState.scrollToPage(currentIndex)
                }
            } catch (e: CancellationException) {
                ensureActive()
                snapshotFlow { pagerState.isScrollInProgress }.first { !it }
            }
        }
    }
}

/** How many chapters are new since the user last looked at them, 0 when that isn't to be shown. */
@Composable
private fun newCount(): Int {
    val context = LocalContext.current
    val preferences = remember { context.appGraph.libraryPreferences }
    val show by preferences.newShowUpdatesCount.collectAsState()
    val count by preferences.newUpdatesCount.collectAsState()
    return if (show) count else 0
}

@Composable
private fun TabPager(
    pages: List<TopLevelRoute>,
    state: PagerState,
    userScrollEnabled: Boolean,
    content: @Composable (TopLevelRoute) -> Unit,
) {
    val stateHolder = rememberSaveableStateHolder()
    HorizontalPager(
        state = state,
        modifier = Modifier.fillMaxSize(),
        userScrollEnabled = userScrollEnabled,
        key = { pages[it].toString() },
    ) { page ->
        val tab = pages[page]
        stateHolder.SaveableStateProvider(tab.toString()) {
            content(tab)
        }
    }
}

/** The tabs down the side of a tablet, when the library's views aren't there. */
@Composable
private fun TabRail(tabs: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.surfaceColorAtElevation(3.dp))
            .windowInsetsPadding(
                WindowInsets.systemBars.union(WindowInsets.displayCutout)
                    .only(WindowInsetsSides.Vertical + WindowInsetsSides.Start),
            ),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
    ) { tabs() }
}

/** A tab in the rail: Mihon's item, shorter, so the library's views keep most of the rail. */
@Composable
private fun RailTabItem(
    tab: TopLevelRoute,
    selected: Boolean,
    badge: (@Composable () -> Unit)?,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val options = tab.options(selected)
    val content = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant
    Column(
        modifier = Modifier
            .width(80.dp)
            .clip(MaterialTheme.shapes.medium)
            .semantics { this.selected = selected }
            .combinedClickable(role = Role.Tab, onLongClick = tabLongClick()(tab), onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(width = 56.dp, height = 28.dp)
                .background(if (selected) colors.secondaryContainer else Color.Transparent, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            BadgedBox(badge = { badge?.invoke() }) {
                Icon(
                    painter = options.icon,
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    tint = content,
                )
            }
        }
        Text(
            text = options.title,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) colors.onSurface else colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The [bar], clear of the screen's edges, and over it what runs, [need]. */
@Composable
private fun PlacedBar(bar: LookBar, need: Need?) {
    // Material's floats over the page
    val margin = appLook.margin
    val floats = LocalLook.current == Look.MATERIAL
    Column {
        if (need != null) NeedLine(need, Modifier.background(lookColors.bg))
        TabBar(
            bar,
            Modifier
                // Taps between the tabs stay with the bar
                .then(if (floats) Modifier else Modifier.background(lookColors.bg).pointerInput(Unit) {})
                // Not the keyboard's: the bar stays under it
                .windowInsetsPadding(
                    WindowInsets.navigationBars.union(WindowInsets.displayCutout)
                        .only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
                )
                .then(if (floats) Modifier.padding(start = margin, end = margin, bottom = margin) else Modifier),
        )
    }
}

/** What holding a tab in the bar does: More goes to the next look. */
@Composable
private fun tabLongClick(): (TopLevelRoute) -> (() -> Unit)? {
    val change = rememberLookChange()
    return { tab -> if (tab == TopLevelRoute.More) ({ change(null) }) else null }
}

/** The bar's sizes for a [size] picked in the settings. */
@Composable
private fun barMetrics(size: TabBarSize): BarMetrics = when (size) {
    TabBarSize.DEFAULT -> BarMetrics(24.dp, 48.dp, MaterialTheme.typography.labelLarge)
    TabBarSize.LARGE -> BarMetrics(28.dp, 56.dp, MaterialTheme.typography.titleMedium)
}

/** The tab the home screen opens on and Back ends on. */
@Composable
fun startTab(): TopLevelRoute {
    val preferences = remember { HomePreferences.instance }
    val opensOn by preferences.opensOn.collectAsState()
    val tabs by preferences.tabs.collectAsState()
    return HomeTabs.start(opensOn, HomeTabs.parse(tabs))
}

/** [up] for a screen that is also a tab ([DownloadsRoute]), which has nothing above it as one. */
@Composable
fun upUnlessTab(up: () -> Unit): (() -> Unit)? = up.takeIf { LocalHomeTabNavigator.current == null }

/**
 * Whether [tab] is the home screen's current tab, not a neighbour the pager shows during a swipe.
 */
@Composable
fun isCurrentTab(tab: TopLevelRoute): Boolean = LocalHomeTabNavigator.current?.let { it.current == tab } ?: true

/** Insets of [bottom] pixels at the bottom edge, read whenever they're asked for. */
private class FloatingBarInsets(private val bottom: () -> Int) : WindowInsets {
    override fun getLeft(density: Density, layoutDirection: LayoutDirection) = 0
    override fun getTop(density: Density) = 0
    override fun getRight(density: Density, layoutDirection: LayoutDirection) = 0
    override fun getBottom(density: Density) = bottom()
}
