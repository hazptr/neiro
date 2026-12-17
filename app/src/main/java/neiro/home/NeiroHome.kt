package neiro.home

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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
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
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import cafe.adriel.voyager.navigator.tab.LocalTabNavigator
import eu.kanade.presentation.util.Tab
import eu.kanade.presentation.util.isTabletUi
import eu.kanade.tachiyomi.ui.library.LibraryTab
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.ui.more.MoreTab
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import mihon.core.metro.metroGraph
import neiro.tour.TourTarget
import neiro.tour.tourTarget
import neiro.ui.LocalFloatingBarInsets
import soup.compose.material.motion.animation.materialFadeThroughIn
import soup.compose.material.motion.animation.materialFadeThroughOut
import tachiyomi.presentation.core.util.collectAsState

/**
 * The home screen's tabs with Neiro's layout: the floating tab bar on phones and swiping between tabs. Draws the
 * tabs and returns true when either is on; returns false, drawing nothing, to leave the screen to Mihon's layout.
 * [item] draws Mihon's own rail or bar item, [badge] a tab's count badge, [showBottomNav] carries the tabs' requests
 * to hide the bar (selection mode).
 */
@Composable
fun neiroHome(
    tabs: List<Tab>,
    showBottomNav: Channel<Boolean>,
    item: @Composable (Tab, NavigationSuiteType) -> Unit,
    badge: @Composable (Tab) -> (@Composable () -> Unit)?,
): Boolean {
    val context = LocalContext.current
    val preferences = remember { context.metroGraph<HomeGraph>().homePreferences }
    val floatingPreference by preferences.floatingNavBar.collectAsState()
    val swipe by preferences.swipeTabs.collectAsState()
    val tabBarSize by preferences.tabBarSize.collectAsState()
    val tabBarLabels by preferences.tabBarLabels.collectAsState()
    val order by preferences.tabOrder.collectAsState()
    val hidden by preferences.hiddenTabs.collectAsState()
    val tabletUi = isTabletUi()
    val floating = floatingPreference && !tabletUi
    if (!floating && !swipe) return false
    val current = LocalTabNavigator.current.current
    // The splash waits for the start tab to load; More, a start tab only here, loads nothing and never says so
    if (current == MoreTab) LaunchedEffect(Unit) { (context as? MainActivity)?.ready = true }
    val shown = remember(tabs, order, hidden, current) {
        HomeTabs.arrange(tabs, HomeTabs.parseOrder(order), hidden, current)
    }
    HomeLayout(
        shown,
        showBottomNav,
        item,
        badge,
        tabletUi = tabletUi,
        floating = floating,
        swipe = swipe,
        barMetrics = TabBarMetrics.of(tabBarSize, labels = tabBarLabels),
    )
    return true
}

@Composable
private fun HomeLayout(
    tabs: List<Tab>,
    showBottomNav: Channel<Boolean>,
    item: @Composable (Tab, NavigationSuiteType) -> Unit,
    badge: @Composable (Tab) -> (@Composable () -> Unit)?,
    tabletUi: Boolean,
    floating: Boolean,
    swipe: Boolean,
    barMetrics: TabBarMetrics,
) {
    val tabNavigator = LocalTabNavigator.current
    val navigator = LocalNavigator.currentOrThrow
    val scope = rememberCoroutineScope()

    val suiteType = when {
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
        showBottomNav.receiveAsFlow().collectLatest { show ->
            selecting = !show
            if (tabletUi || show) suiteState.show() else suiteState.hide()
        }
    }

    val currentIndex = tabs.indexOfFirst { it::class == tabNavigator.current::class }.coerceAtLeast(0)
    val pagerState = rememberPagerState(initialPage = currentIndex) { tabs.size }
    // The list changes while the effects below run: the user rearranges tabs, a hidden tab is opened and closed
    val latestTabs by rememberUpdatedState(tabs)
    if (swipe) {
        // The pager follows the current tab (taps, opened from elsewhere) and the tab follows a swipe once it settles
        LaunchedEffect(pagerState) {
            // The saved page is stale when swiping was off
            pagerState.scrollToPage(tabs.indexOfFirst { it::class == tabNavigator.current::class }.coerceAtLeast(0))
            snapshotFlow { pagerState.settledPage }.drop(1).collect { page ->
                val tab = latestTabs.getOrNull(page) ?: return@collect
                if (tab::class != tabNavigator.current::class) tabNavigator.current = tab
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
            TabPager(tabs, pagerState, userScrollEnabled = !selecting)
        } else {
            TabFade()
        }
    }

    neiro.tour.FeatureTour(swipe) {
        NavigationSuiteScaffold(
            navigationSuiteType = suiteType,
            state = suiteState,
            navigationSuiteColors = NavigationSuiteDefaults.colors(
                navigationRailContainerColor = MaterialTheme.colorScheme.surfaceColorAtElevation(3.dp),
            ),
            navigationItemVerticalArrangement = Arrangement.Center,
            navigationItems = {
                if (!floating) tabs.fastForEach { item(it, suiteType) }
            },
        ) {
            if (!floating) {
                pages()
                return@NavigationSuiteScaffold
            }
            // The tabs draw under the bar; their Scaffolds keep content clear of it through LocalFloatingBarInsets
            Box(Modifier.fillMaxSize()) {
                CompositionLocalProvider(LocalFloatingBarInsets provides barInsets) {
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
                    FloatingTabBar(
                        tabs = tabs,
                        selectedIndex = if (swipe) pagerState.currentPage else currentIndex,
                        badge = badge,
                        metrics = barMetrics,
                        onClick = { tab ->
                            if (tab::class != tabNavigator.current::class) {
                                tabNavigator.current = tab
                            } else {
                                scope.launch { tab.onReselect(navigator) }
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun TabPager(tabs: List<Tab>, state: PagerState, userScrollEnabled: Boolean) {
    val tabNavigator = LocalTabNavigator.current
    HorizontalPager(
        state = state,
        modifier = Modifier.fillMaxSize(),
        userScrollEnabled = userScrollEnabled,
        key = { tabs[it].key },
    ) { page ->
        val tab = tabs[page]
        tabNavigator.saveableState(key = "currentTab", tab) {
            tab.Content()
        }
    }
}

/** Mihon's tab switch, for the floating bar without swiping. */
@Composable
private fun TabFade() {
    val tabNavigator = LocalTabNavigator.current
    AnimatedContent(
        targetState = tabNavigator.current,
        transitionSpec = {
            materialFadeThroughIn(
                initialScale = 1f,
                durationMillis = TAB_FADE_DURATION,
            ) togetherWith materialFadeThroughOut(durationMillis = TAB_FADE_DURATION)
        },
        label = "tabContent",
    ) {
        tabNavigator.saveableState(key = "currentTab", it) {
            it.Content()
        }
    }
}

@Composable
private fun FloatingTabBar(
    tabs: List<Tab>,
    selectedIndex: Int,
    badge: @Composable (Tab) -> (@Composable () -> Unit)?,
    metrics: TabBarMetrics,
    onClick: (Tab) -> Unit,
) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(
                WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
            )
            .padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        // The selected tab's label shows only when it fits in full next to the other tabs' icons
        val selectedTab = tabs.getOrNull(selectedIndex)
        val hasBadge = selectedTab != null && badge(selectedTab) != null
        val labelRoom = maxWidth - BAR_PADDING * 2 - (metrics.itemSize + ITEM_SPACING) * (tabs.size - 1) -
            (metrics.selectedPadding * 2 + metrics.iconSize) - if (hasBadge) 16.dp else 8.dp
        val measurer = rememberTextMeasurer()
        val labelStyle = metrics.labelStyle()
        val density = LocalDensity.current
        val showLabel = metrics.labels && selectedTab != null && with(density) {
            measurer.measure(selectedTab.options.title, labelStyle, maxLines = 1).size.width.toDp() <= labelRoom
        }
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
                            .then(if (tab is MoreTab) Modifier.tourTarget(TourTarget.MoreTab) else Modifier),
                    )
                }
            }
        }
    }
}

@Composable
private fun FloatingTabItem(
    tab: Tab,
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
            .widthIn(min = metrics.itemSize)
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
    tab: Tab,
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
    Row(
        modifier = Modifier.padding(horizontal = padding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BadgedBox(badge = { badge?.invoke() }) {
            Icon(
                painter = tab.options.icon!!,
                contentDescription = tab.options.title,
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
                text = tab.options.title,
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

/** The floating tab bar's dimensions for one [TabBarSize]; [labels] off never shows the selected tab's name. */
private data class TabBarMetrics(
    val itemSize: Dp,
    val iconSize: Dp,
    val padding: Dp,
    val selectedPadding: Dp,
    val labels: Boolean,
    private val size: TabBarSize,
) {
    @Composable
    fun labelStyle(): TextStyle = when (size) {
        TabBarSize.DEFAULT -> MaterialTheme.typography.labelLarge
        TabBarSize.LARGE -> MaterialTheme.typography.titleMedium
    }

    companion object {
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
fun startTab(): Tab {
    val context = LocalContext.current
    val preferences = remember { context.metroGraph<HomeGraph>().homePreferences }
    val floating by preferences.floatingNavBar.collectAsState()
    val swipe by preferences.swipeTabs.collectAsState()
    val order by preferences.tabOrder.collectAsState()
    val hidden by preferences.hiddenTabs.collectAsState()
    if (!(floating && !isTabletUi()) && !swipe) return LibraryTab
    return HomeTabs.arrange(HomeTabs.all, HomeTabs.parseOrder(order), hidden, current = null).first()
}

/** Whether [tab] is the home screen's current tab, not a neighbour the pager shows during a swipe. */
@Composable
fun isCurrentTab(tab: Tab): Boolean = LocalTabNavigator.current.current::class == tab::class

/** Insets of [bottom] pixels at the bottom edge, read whenever they're asked for. */
private class FloatingBarInsets(private val bottom: () -> Int) : WindowInsets {
    override fun getLeft(density: Density, layoutDirection: LayoutDirection) = 0
    override fun getTop(density: Density) = 0
    override fun getRight(density: Density, layoutDirection: LayoutDirection) = 0
    override fun getBottom(density: Density) = bottom()
}
