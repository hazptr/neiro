package neiro.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.material3.adaptive.navigationsuite.rememberNavigationSuiteScaffoldState
import androidx.compose.material3.ripple
import androidx.compose.material3.surfaceColorAtElevation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastForEach
import androidx.navigation3.runtime.result.LocalResultEventBus
import androidx.navigation3.runtime.result.ResultEffect
import eu.kanade.tachiyomi.ui.browse.BrowseShowExtensionsEvent
import eu.kanade.tachiyomi.ui.browse.BrowseTab
import eu.kanade.tachiyomi.ui.history.HistoryTab
import eu.kanade.tachiyomi.ui.home.ShowBottomNavEvent
import eu.kanade.tachiyomi.ui.home.TabEvent
import eu.kanade.tachiyomi.ui.home.TopLevelRoute
import eu.kanade.tachiyomi.ui.library.LibrarySearchEvent
import eu.kanade.tachiyomi.ui.library.LibraryTab
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.ui.more.MoreTab
import eu.kanade.tachiyomi.ui.updates.UpdatesTab
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import mihon.core.metro.metroGraph
import mihon.core.navigation.DownloadQueueRoute
import mihon.core.navigation.LocalNavigator
import mihon.core.navigation.MangaRoute
import mihon.core.navigation.Navigator
import mihon.presentation.core.util.isTabletUi
import neiro.library.LibraryBottomControls
import neiro.library.LibraryChrome
import neiro.library.LibraryRail
import neiro.library.LocalLibraryControlsHosted
import neiro.library.LocalLibraryRail
import neiro.settings.newSettingsBadge
import neiro.tour.TourTarget
import neiro.tour.tourTarget
import neiro.ui.LocalFloatingBarInsets
import soup.compose.material.motion.animation.materialFadeThroughIn
import soup.compose.material.motion.animation.materialFadeThroughOut
import tachiyomi.presentation.core.util.collectAsState

/**
 * The home screen's tabs with Neiro's layout: the floating tab bar on phones and swiping between tabs. Draws the
 * tabs and returns true when either is on; returns false, drawing nothing, to leave the screen to Mihon's layout.
 * [tabNavigator] is Mihon's tab stack, [item] draws Mihon's own rail or bar item, [badge] a tab's count badge.
 * With Neiro's layout, the tabs' requests to hide the bar (selection mode) and to switch tabs come here, not to
 * Mihon's handlers after the call.
 */
@Composable
fun neiroHome(
    tabNavigator: Navigator,
    tabs: List<TopLevelRoute>,
    item: @Composable (TopLevelRoute, NavigationSuiteType) -> Unit,
    badge: @Composable (TopLevelRoute) -> (@Composable () -> Unit)?,
): Boolean {
    val context = LocalContext.current
    val preferences = remember { context.metroGraph<HomeGraph>().homePreferences }
    val floatingPreference by preferences.floatingNavBar.collectAsState()
    val swipe by preferences.swipeTabs.collectAsState()
    val tabBarSize by preferences.tabBarSize.collectAsState()
    val tabBarLabels by preferences.tabBarLabels.collectAsState()
    val order by preferences.tabOrder.collectAsState()
    val hidden by preferences.hiddenTabs.collectAsState()
    val classicLibrary by preferences.classicLibrary.collectAsState()
    val tabletUi = isTabletUi()
    val floating = floatingPreference && !tabletUi
    if (!neiroLayout(floatingPreference, swipe, classicLibrary, tabletUi)) return false
    val current = tabNavigator.current as TopLevelRoute
    // The splash waits for the start tab to load; More, a start tab only here, loads nothing and never says so
    if (current == TopLevelRoute.More) LaunchedEffect(Unit) { (context as? MainActivity)?.ready = true }
    val shown = remember(tabs, order, hidden, current) {
        HomeTabs.arrange(tabs, HomeTabs.parseOrder(order), hidden, current)
    }
    TabEvents(tabNavigator)
    BackHandler(enabled = tabNavigator.canPop) { tabNavigator.pop() }
    CompositionLocalProvider(LocalHomeTabNavigator provides tabNavigator) {
        HomeLayout(
            tabNavigator,
            shown,
            item,
            badge = { tab -> badge(tab) ?: newSettingsBadge(tab) },
            tabletUi = tabletUi,
            floating = floating,
            // Tablets: the library's views take the rail's Library item, unless the library is hidden (opening it
            // from a tag or shortcut shows it for a while, which mustn't swap the rail and rebuild every tab)
            viewRail = tabletUi && !classicLibrary && HomeTabs.id(TopLevelRoute.Library) !in hidden,
            swipe = swipe,
            barMetrics = TabBarMetrics.of(tabBarSize, labels = tabBarLabels),
        )
    }
    return true
}

/** Mihon's handling of `TabEvent`, which its home screen does after the point Neiro's layout returns from. */
@Composable
private fun TabEvents(tabNavigator: Navigator) {
    val navigator = LocalNavigator.current
    val resultEventBus = LocalResultEventBus.current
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
            is TabEvent.More -> TopLevelRoute.More
        }
        tabNavigator.replaceAll(route)

        if (it is TabEvent.Library && it.mangaIdToOpen != null) {
            navigator.push(MangaRoute(it.mangaIdToOpen))
        }
        if (it is TabEvent.More && it.toDownloads) {
            navigator.push(DownloadQueueRoute)
        }
    }
}

/** Mihon's tab contents, as its home screen's entry provider draws them. */
@Composable
private fun TabContent(tab: TopLevelRoute) {
    when (tab) {
        TopLevelRoute.Library -> LibraryTab()
        TopLevelRoute.Updates -> UpdatesTab()
        TopLevelRoute.History -> HistoryTab()
        TopLevelRoute.Browse -> BrowseTab()
        TopLevelRoute.More -> MoreTab()
    }
}

private val LocalHomeTabNavigator = compositionLocalOf<Navigator?> { null }

@Composable
private fun HomeLayout(
    tabNavigator: Navigator,
    tabs: List<TopLevelRoute>,
    item: @Composable (TopLevelRoute, NavigationSuiteType) -> Unit,
    badge: @Composable (TopLevelRoute) -> (@Composable () -> Unit)?,
    tabletUi: Boolean,
    floating: Boolean,
    viewRail: Boolean,
    swipe: Boolean,
    barMetrics: TabBarMetrics,
) {
    val resultEventBus = LocalResultEventBus.current
    val stateHolder = rememberSaveableStateHolder()

    val suiteType = when {
        viewRail -> NavigationSuiteType.None
        tabletUi -> NavigationSuiteType.NavigationRail
        floating -> NavigationSuiteType.None
        else -> NavigationSuiteType.NavigationBar
    }
    val suiteState = rememberNavigationSuiteScaffoldState()
    // A tab asks to hide the bar while it selects items (selection mode); swiping stops then too, also on tablets,
    // where the rail stays
    var selecting by remember { mutableStateOf(false) }
    val barVisible = tabletUi || !selecting
    LaunchedEffect(suiteState, tabletUi) {
        if (tabletUi) suiteState.show()
    }
    ResultEffect<ShowBottomNavEvent> {
        selecting = !it.visible
        if (tabletUi || it.visible) suiteState.show() else suiteState.hide()
    }

    val currentIndex = tabs.indexOf(tabNavigator.current).coerceAtLeast(0)
    val pagerState = rememberPagerState(initialPage = currentIndex) { tabs.size }
    // The list changes while the effects below run: the user rearranges tabs, a hidden tab is opened and closed
    val latestTabs by rememberUpdatedState(tabs)
    if (swipe) {
        // The pager follows the current tab (taps, opened from elsewhere) and the tab follows a swipe once it settles
        LaunchedEffect(pagerState) {
            // The saved page is stale when swiping was off
            pagerState.scrollToPage(tabs.indexOf(tabNavigator.current).coerceAtLeast(0))
            snapshotFlow { pagerState.settledPage }.drop(1).collect { page ->
                val tab = latestTabs.getOrNull(page) ?: return@collect
                if (tab != tabNavigator.current) tabNavigator.replaceAll(tab)
            }
        }
        LaunchedEffect(currentIndex) {
            while (pagerState.settledPage != currentIndex) {
                // A drag in progress takes precedence and cancels the scroll; try again once it ends
                try {
                    pagerState.scrollToPage(currentIndex)
                } catch (e: CancellationException) {
                    ensureActive()
                    snapshotFlow { pagerState.isScrollInProgress }.first { !it }
                }
            }
        }
    }

    // Read at layout time, so the bar sliding away relayouts the tabs without recomposing them
    val barHeight = remember { mutableIntStateOf(0) }
    val barShown by rememberUpdatedState(barVisible)
    val barInsets = remember { FloatingBarInsets { if (barShown) barHeight.intValue else 0 } }

    val pages: @Composable () -> Unit = {
        if (swipe) {
            TabPager(tabs, pagerState, stateHolder, userScrollEnabled = !selecting)
        } else {
            TabFade(tabNavigator, stateHolder)
        }
    }

    neiro.tour.FeatureTour(neiro.tour.TourScope.Home, swipe) {
        NavigationSuiteScaffold(
            navigationSuiteType = suiteType,
            state = suiteState,
            navigationSuiteColors = NavigationSuiteDefaults.colors(
                navigationRailContainerColor = MaterialTheme.colorScheme.surfaceColorAtElevation(3.dp),
            ),
            navigationItemVerticalArrangement = Arrangement.Center,
            navigationItems = {
                if (!floating && !viewRail) tabs.fastForEach { item(it, suiteType) }
            },
        ) {
            if (viewRail) {
                val selectedIndex = if (swipe) pagerState.currentPage else currentIndex
                Row(Modifier.fillMaxSize()) {
                    LibraryRail(
                        tabs = tabs.filter { it != TopLevelRoute.Library },
                        libraryShown = tabs.getOrNull(selectedIndex) == TopLevelRoute.Library,
                        onOpenLibrary = {
                            if (tabNavigator.current != TopLevelRoute.Library) {
                                tabNavigator.replaceAll(TopLevelRoute.Library)
                            }
                        },
                        tab = { tab ->
                            RailTabItem(tab, selected = tab == tabs.getOrNull(selectedIndex), badge = badge(tab)) {
                                if (tab != tabNavigator.current) {
                                    tabNavigator.replaceAll(tab)
                                } else {
                                    resultEventBus.sendResult(resultKey = tab.reselectEventKey, result = Unit)
                                }
                            }
                        },
                    )
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .consumeWindowInsets(
                                WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Start),
                            ),
                    ) {
                        CompositionLocalProvider(LocalLibraryRail provides true) { pages() }
                    }
                }
                return@NavigationSuiteScaffold
            }
            if (!floating) {
                pages()
                return@NavigationSuiteScaffold
            }
            // The tabs draw under the bar; their Scaffolds keep content clear of it through LocalFloatingBarInsets
            Box(Modifier.fillMaxSize()) {
                CompositionLocalProvider(
                    LocalFloatingBarInsets provides barInsets,
                    LocalLibraryControlsHosted provides true,
                ) {
                    pages()
                }
                AnimatedVisibility(
                    visible = barVisible,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .onSizeChanged { barHeight.intValue = it.height },
                    enter = slideInVertically { it } + fadeIn(),
                    exit = slideOutVertically { it } + fadeOut(),
                ) {
                    val selectedIndex = if (swipe) pagerState.currentPage else currentIndex
                    val label = tabLabel(tabs.getOrNull(selectedIndex), tabs.size, badge, barMetrics)
                    // The library's Search button and Continue pill join the bar while the library is shown
                    LibraryBottomControls(
                        actions = LibraryChrome.actions.takeIf {
                            tabs.getOrNull(selectedIndex) == TopLevelRoute.Library
                        },
                        buttonSize = barMetrics.barHeight,
                        barFits = { width -> barMetrics.fits(width, tabs.size) },
                        bar = { modifier ->
                            FloatingTabBar(
                                tabs = tabs,
                                selectedIndex = selectedIndex,
                                badge = badge,
                                barMetrics = barMetrics,
                                label = label,
                                onClick = { tab ->
                                    if (tab != tabNavigator.current) {
                                        tabNavigator.replaceAll(tab)
                                    } else {
                                        resultEventBus.sendResult(resultKey = tab.reselectEventKey, result = Unit)
                                    }
                                },
                                modifier = modifier,
                            )
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun TabPager(
    tabs: List<TopLevelRoute>,
    state: PagerState,
    stateHolder: SaveableStateHolder,
    userScrollEnabled: Boolean,
) {
    HorizontalPager(
        state = state,
        modifier = Modifier.fillMaxSize(),
        userScrollEnabled = userScrollEnabled,
        key = { tabs[it].toString() },
    ) { page ->
        val tab = tabs[page]
        stateHolder.SaveableStateProvider(tab.toString()) {
            TabContent(tab)
        }
    }
}

/** Mihon's tab switch, for the floating bar without swiping. */
@Composable
private fun TabFade(tabNavigator: Navigator, stateHolder: SaveableStateHolder) {
    AnimatedContent(
        targetState = tabNavigator.current as TopLevelRoute,
        transitionSpec = {
            materialFadeThroughIn(
                initialScale = 1f,
                durationMillis = TAB_FADE_DURATION,
            ) togetherWith materialFadeThroughOut(durationMillis = TAB_FADE_DURATION)
        },
        label = "tabContent",
    ) {
        stateHolder.SaveableStateProvider(it.toString()) {
            TabContent(it)
        }
    }
}

/** A tab in the library views' rail: Mihon's rail item, shorter, so the views keep most of the rail. */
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
            .then(if (tab == TopLevelRoute.More) Modifier.tourTarget(TourTarget.MoreTab) else Modifier)
            .clip(MaterialTheme.shapes.medium)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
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

@Composable
private fun FloatingTabBar(
    tabs: List<TopLevelRoute>,
    selectedIndex: Int,
    badge: @Composable (TopLevelRoute) -> (@Composable () -> Unit)?,
    barMetrics: TabBarMetrics,
    label: Dp?,
    onClick: (TopLevelRoute) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier, contentAlignment = Alignment.Center) {
        val labelStyle = barMetrics.labelStyle()
        // Narrow screens with the library's buttons beside the bar: the tabs give up width to fit
        val metrics = barMetrics.fitting(maxWidth, tabs.size, label)
        val showLabel = metrics.labels && label != null
        Surface(
            modifier = Modifier.tourTarget(TourTarget.TabBar),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shadowElevation = 3.dp,
        ) {
            Row(
                modifier = Modifier
                    .selectableGroup()
                    .padding(BAR_PADDING),
                horizontalArrangement = Arrangement.spacedBy(ITEM_SPACING),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                tabs.forEachIndexed { index, tab ->
                    val selected = index == selectedIndex
                    FloatingTabItem(
                        tab = tab,
                        selected = selected,
                        showLabel = selected && showLabel,
                        badge = badge(tab),
                        metrics = metrics,
                        labelStyle = labelStyle,
                        onClick = { onClick(tab) },
                        modifier = Modifier
                            .then(if (selected) Modifier.weight(1f, fill = false) else Modifier)
                            .then(
                                when (tab) {
                                    TopLevelRoute.More -> Modifier.tourTarget(TourTarget.MoreTab)
                                    TopLevelRoute.Library -> Modifier.tourTarget(TourTarget.LibraryFilters)
                                    else -> Modifier
                                },
                            ),
                    )
                }
            }
        }
    }
}

/**
 * The width [selected]'s label takes next to its icon in the floating tab bar of [count] tabs, its gap and room for
 * rounding included; null when labels are off.
 */
@Composable
private fun tabLabel(
    selected: TopLevelRoute?,
    count: Int,
    badge: @Composable (TopLevelRoute) -> (@Composable () -> Unit)?,
    barMetrics: TabBarMetrics,
): Dp? {
    val measurer = rememberTextMeasurer()
    val labelStyle = barMetrics.labelStyle()
    if (selected == null || !barMetrics.labels) return null
    val hasBadge = badge(selected) != null
    val title = selected.options(true).title
    val density = LocalDensity.current
    val width = with(density) { measurer.measure(title, labelStyle, maxLines = 1).size.width.toDp() }
    return width + (if (hasBadge) 16.dp else 8.dp) + TabBarMetrics.labelSlack(count, density.density)
}

@Composable
private fun FloatingTabItem(
    tab: TopLevelRoute,
    selected: Boolean,
    showLabel: Boolean,
    badge: (@Composable () -> Unit)?,
    metrics: TabBarMetrics,
    labelStyle: TextStyle,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val background by animateColorAsState(
        targetValue = if (selected) colors.secondaryContainer else Color.Transparent,
        label = "tabBackground",
    )
    val content by animateColorAsState(
        targetValue = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant,
        label = "tabContent",
    )
    // The indicator is clipped to its pill on its own layer, so a badge can reach past the item's edge
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .height(metrics.itemSize)
            .widthIn(min = metrics.itemWidth)
            .selectable(
                selected = selected,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .matchParentSize()
                .clip(CircleShape)
                .background(background)
                .indication(interactionSource, ripple()),
        )
        FloatingTabContent(tab, selected, showLabel, badge, content, metrics, labelStyle)
    }
}

@Composable
private fun FloatingTabContent(
    tab: TopLevelRoute,
    selected: Boolean,
    showLabel: Boolean,
    badge: (@Composable () -> Unit)?,
    content: Color,
    metrics: TabBarMetrics,
    labelStyle: TextStyle,
) {
    val padding by animateDpAsState(
        if (selected) metrics.selectedPadding else metrics.padding,
        label = "tabPadding",
    )
    val options = tab.options(selected)
    Row(
        modifier = Modifier.padding(horizontal = padding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BadgedBox(badge = { badge?.invoke() }) {
            Icon(
                painter = options.icon,
                contentDescription = options.title,
                modifier = Modifier.size(metrics.iconSize),
                tint = content,
            )
        }
        AnimatedVisibility(
            visible = showLabel,
            enter = expandHorizontally() + fadeIn(),
            exit = shrinkHorizontally() + fadeOut(),
        ) {
            Text(
                text = options.title,
                modifier = Modifier
                    .padding(start = if (badge != null) 16.dp else 8.dp)
                    .clearAndSetSemantics {},
                color = content,
                style = labelStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private const val TAB_FADE_DURATION = 200
private val BAR_PADDING = 8.dp
private val ITEM_SPACING = 2.dp
private val MIN_ITEM_INSET = 4.dp
private val MIN_LABEL_ITEM = 36.dp

/** The floating tab bar's dimensions for one [TabBarSize]; [labels] off never shows the selected tab's name. */
internal data class TabBarMetrics(
    val itemSize: Dp,
    val iconSize: Dp,
    val padding: Dp,
    val selectedPadding: Dp,
    val labels: Boolean,
    private val size: TabBarSize,
    val itemWidth: Dp = itemSize,
) {
    /** The bar's height: an item and the bar's padding around it. */
    val barHeight: Dp get() = itemSize + BAR_PADDING * 2

    /**
     * These metrics fitted to [count] tabs in [width], the selected one with [label] (its width and gap, null for
     * none) next to its icon: the other tabs narrow (down to [MIN_LABEL_ITEM]), then the selected one's ends (down to
     * the others' [padding]), to keep the label, which goes only when that isn't enough; without it, all tabs narrow
     * when they still don't fit.
     */
    fun fitting(width: Dp, count: Int, label: Dp?): TabBarMetrics {
        if (count == 0) return this
        if (label != null && labels) {
            for (ends in listOf(selectedPadding, padding).distinct()) {
                val room = width - BAR_PADDING * 2 - ITEM_SPACING * (count - 1) - ends * 2 - iconSize - label
                if (count == 1) {
                    if (room >= 0.dp) return copy(selectedPadding = ends)
                    continue
                }
                val others = room / (count - 1)
                if (others >= itemWidth) return copy(selectedPadding = ends)
                if (others >= MIN_LABEL_ITEM) {
                    return copy(
                        itemWidth = others,
                        padding = ((others - iconSize) / 2).coerceAtLeast(MIN_ITEM_INSET),
                        selectedPadding = ends,
                    )
                }
            }
        }
        val selected = selectedPadding * 2 + iconSize
        val room = width - BAR_PADDING * 2 - ITEM_SPACING * (count - 1) - selected
        if (itemWidth * (count - 1) <= room) return copy(labels = false)
        val item = (width - BAR_PADDING * 2 - ITEM_SPACING * (count - 1)) / count
        val inset = ((item - iconSize) / 2).coerceAtLeast(MIN_ITEM_INSET)
        return copy(itemWidth = item, padding = inset, selectedPadding = inset, labels = false)
    }

    /** Whether [count] tabs fit in [width], narrowed down to [MIN_LABEL_ITEM] each with the label gone if need be. */
    fun fits(width: Dp, count: Int): Boolean =
        count == 0 || width >= BAR_PADDING * 2 + ITEM_SPACING * (count - 1) + MIN_LABEL_ITEM * count

    @Composable
    fun labelStyle(): TextStyle = when (size) {
        TabBarSize.DEFAULT -> MaterialTheme.typography.labelLarge
        TabBarSize.LARGE -> MaterialTheme.typography.titleMedium
    }

    companion object {
        /**
         * Room for pixel rounding next to the label of a bar of [count] tabs at [density], so a label that just fits
         * isn't cut short: a pixel for each tab's rounding and one for the label's.
         */
        fun labelSlack(count: Int, density: Float): Dp = ((count + 1) / density).dp

        fun of(size: TabBarSize, labels: Boolean) = when (size) {
            TabBarSize.DEFAULT -> TabBarMetrics(
                itemSize = 48.dp,
                iconSize = 24.dp,
                padding = 12.dp,
                selectedPadding = 16.dp,
                labels = labels,
                size = size,
            )
            TabBarSize.LARGE -> TabBarMetrics(
                itemSize = 56.dp,
                iconSize = 28.dp,
                padding = 14.dp,
                selectedPadding = 18.dp,
                labels = labels,
                size = size,
            )
        }
    }
}

/**
 * The tab the home screen opens on and Back returns to: Library, or with Neiro's layout on and Library hidden, the
 * first tab shown.
 */
@Composable
fun startTab(): TopLevelRoute {
    val context = LocalContext.current
    val preferences = remember { context.metroGraph<HomeGraph>().homePreferences }
    val floating by preferences.floatingNavBar.collectAsState()
    val swipe by preferences.swipeTabs.collectAsState()
    val order by preferences.tabOrder.collectAsState()
    val hidden by preferences.hiddenTabs.collectAsState()
    val classicLibrary by preferences.classicLibrary.collectAsState()
    if (!neiroLayout(floating, swipe, classicLibrary, isTabletUi())) return TopLevelRoute.Library
    return HomeTabs.arrange(HomeTabs.all, HomeTabs.parseOrder(order), hidden, current = null).first()
}

/**
 * Whether the home screen takes Neiro's layout: the floating tab bar on phones, swiping between tabs, or on tablets the
 * rail with the library's views (any library but the classic one).
 */
private fun neiroLayout(floatingBar: Boolean, swipe: Boolean, classicLibrary: Boolean, tabletUi: Boolean): Boolean =
    (floatingBar && !tabletUi) || swipe || (tabletUi && !classicLibrary)

/**
 * Whether [tab] is the home screen's current tab, not a neighbour the pager shows during a swipe. Always true under
 * Mihon's layout, which composes only the current tab.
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
