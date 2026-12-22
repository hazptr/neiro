package neiro.tour

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.icerock.moko.resources.StringResource
import kotlinx.coroutines.delay
import mihon.core.metro.metroGraph
import mihon.presentation.core.util.isTabletUi
import neiro.home.HomeGraph
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import kotlin.math.min

/** One stop of the tour: a part of the screen and what to say about it. Each is shown once, the first time it's seen. */
internal enum class TourStep(
    val target: TourTarget,
    val title: StringResource,
    val body: StringResource,
    val scope: TourScope = TourScope.Home,
) {
    LibraryViews(TourTarget.LibraryViews, MR.strings.neiro_tour_views_title, MR.strings.neiro_tour_views),
    ViewMenu(TourTarget.LibraryViews, MR.strings.neiro_tour_view_menu_title, MR.strings.neiro_tour_view_menu),
    Subviews(TourTarget.LibrarySubviews, MR.strings.neiro_tour_subviews_title, MR.strings.neiro_tour_subviews),
    LibrarySearch(TourTarget.LibrarySearch, MR.strings.action_search, MR.strings.neiro_tour_search),
    LibraryFilters(TourTarget.LibraryFilters, MR.strings.action_filter, MR.strings.neiro_tour_filters),
    TabBar(TourTarget.TabBar, MR.strings.neiro_floating_nav_bar, MR.strings.neiro_tour_tab_bar),
    Settings(TourTarget.MoreTab, MR.strings.neiro_settings_title, MR.strings.neiro_tour_settings),
    BrowseSearch(
        TourTarget.BrowseSearch,
        MR.strings.action_search,
        MR.strings.neiro_tour_browse_search,
    ),
    Languages(TourTarget.LanguageChips, MR.strings.neiro_tour_languages_title, MR.strings.neiro_tour_languages),
    Dock(TourTarget.PinnedDock, MR.strings.neiro_tour_dock_title, MR.strings.neiro_tour_dock),
    Source(TourTarget.BrowseSource, MR.strings.label_sources, MR.strings.neiro_tour_source),
    GetSources(TourTarget.GetSources, MR.strings.neiro_browse_get_sources, MR.strings.neiro_tour_get_sources),
    QuickChips(
        TourTarget.QuickChips,
        MR.strings.neiro_quick_chips,
        MR.strings.neiro_tour_quick_chips,
        TourScope.Series,
    ),
    ShowOnly(
        TourTarget.SoloChip,
        MR.strings.neiro_tour_show_only_title,
        MR.strings.neiro_tour_show_only,
        TourScope.Series,
    ),
    AllSettings(
        TourTarget.ChapterFilter,
        MR.strings.neiro_tour_all_settings_title,
        MR.strings.neiro_tour_all_settings,
        TourScope.Series,
    ),
}

/** Whether [rect] lies fully inside a window of [window]'s size. */
internal fun fitsWindow(rect: Rect, window: IntSize): Boolean =
    rect.left >= 0f && rect.right <= window.width && rect.top >= 0f && rect.bottom <= window.height

/**
 * The steps of [scope] to play now: those not [seen] whose target is fully on screen ([bounds] in a window of
 * [window]'s size), top to bottom or in declared order as the scope plays them.
 */
internal fun pendingSteps(
    scope: TourScope,
    seen: Set<String>,
    bounds: Map<TourTarget, Rect>,
    window: IntSize,
): List<TourStep> {
    val steps = TourStep.entries.filter { step ->
        step.scope == scope && step.name !in seen && bounds[step.target]?.let { fitsWindow(it, window) } == true
    }
    return if (scope.inPlaceOrder) steps.sortedBy { bounds[it.target]?.top } else steps
}

/**
 * Draws [content] and points out [scope]'s Neiro features over it, each the first time it is fully on screen: on the
 * home screen the library's views, subviews, search and filters, the tab bar and Browse's parts as the user reaches
 * them; on the series page the quick chips and the chapter settings. The steps on screen together play
 * as one tour ([pendingSteps]); they count as seen on Done, Skip or back. A new feature is a new [TourStep].
 *
 * @param swipe whether the home tabs swipe, for the tab bar's step.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FeatureTour(scope: TourScope, swipe: Boolean = false, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val preferences = remember { context.metroGraph<HomeGraph>().homePreferences }
    val window = LocalWindowInfo.current.containerSize
    val imeVisible = WindowInsets.isImeVisible
    val tablet = isTabletUi()
    var steps by remember { mutableStateOf<List<TourStep>>(emptyList()) }
    var index by remember { mutableIntStateOf(0) }

    val showing by remember(window) {
        derivedStateOf {
            TourStep.entries.filter { step ->
                step.scope == scope && TourTargets.bounds[step.target]?.let { fitsWindow(it, window) } == true
            }
                .toSet()
        }
    }

    LaunchedEffect(showing, steps.isEmpty(), imeVisible) {
        // Not while the user types in a search field
        if (steps.isNotEmpty() || imeVisible) return@LaunchedEffect
        val seen = preferences.tourSeen.get()
        if (showing.all { it.name in seen }) return@LaunchedEffect
        // Lets the screen load and lay out, and a swipe past it move on. A new install's onboarding opens over the
        // home screen within this wait and cancels it; the tour starts again when the home screen is back.
        delay(1200)
        index = 0
        steps = pendingSteps(scope, seen, TourTargets.bounds.toMap(), window)
    }

    val step = steps.getOrNull(index)
    Box(Modifier.fillMaxSize()) {
        // While a step shows, the screen under it is out of reach for touch and for accessibility services
        Box(if (step != null) Modifier.clearAndSetSemantics {} else Modifier) { content() }
        if (step == null) return@Box
        val finish = {
            preferences.tourSeen.set(preferences.tourSeen.get() + steps.map { it.name })
            steps = emptyList()
        }
        BackHandler(onBack = finish)
        TourOverlay(
            step = step,
            body = when {
                step == TourStep.TabBar && !swipe -> MR.strings.neiro_tour_tab_bar_no_swipe
                // Tablets have no Library tab: the step points at the filter icon above the library
                step == TourStep.LibraryFilters && tablet -> MR.strings.neiro_tour_filters_tablet
                else -> step.body
            },
            number = index + 1,
            count = steps.size,
            onNext = { if (index == steps.lastIndex) finish() else index++ },
            onSkip = finish,
        )
    }
}

@Composable
private fun TourOverlay(
    step: TourStep,
    body: StringResource,
    number: Int,
    count: Int,
    onNext: () -> Unit,
    onSkip: () -> Unit,
) {
    val density = LocalDensity.current
    var origin by remember { mutableStateOf(Offset.Zero) }
    // Keeps the last known place while a target re-lays out
    var target by remember { mutableStateOf(Rect.Zero) }
    TourTargets.bounds[step.target]?.let { target = it }
    val margin = with(density) { 6.dp.toPx() }
    val hole = target.translate(-origin).inflate(margin)
    val left by animateFloatAsState(hole.left, label = "tourLeft")
    val top by animateFloatAsState(hole.top, label = "tourTop")
    val right by animateFloatAsState(hole.right, label = "tourRight")
    val bottom by animateFloatAsState(hole.bottom, label = "tourBottom")
    val maxRadius = with(density) { 28.dp.toPx() }
    val scrim = Color.Black.copy(alpha = 0.72f)
    val safe = WindowInsets.safeDrawing
    val gap = with(density) { 16.dp.roundToPx() }
    val minRoom = with(density) { 200.dp.roundToPx() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { origin = it.positionInWindow() }
            // Keeps taps and swipes off the screen under the tour: being hit is enough, consuming them here would
            // cancel a press on the card's buttons as soon as the finger moves
            .pointerInput(Unit) {}
            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
            .drawBehindHole(scrim, Rect(left, top, right, bottom), maxRadius),
    ) {
        TourCard(
            step = step,
            body = body,
            number = number,
            count = count,
            onNext = onNext,
            onSkip = onSkip,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                // On the side of the target with more room, inside the system bars, scrolling when it doesn't fit
                .layout { measurable, constraints ->
                    val minY = safe.getTop(this) + gap
                    val maxY = constraints.maxHeight - safe.getBottom(this) - gap
                    val roomBelow = maxY - (hole.bottom.toInt() + gap)
                    val roomAbove = (hole.top.toInt() - gap) - minY
                    val below = roomBelow >= roomAbove
                    // A target filling the screen leaves no room on either side; the card then covers part of it
                    val room = (if (below) roomBelow else roomAbove).coerceAtLeast(min(maxY - minY, minRoom))
                    val placeable = measurable.measure(
                        constraints.copy(minHeight = 0, maxHeight = room.coerceAtLeast(0)),
                    )
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        val y = if (below) hole.bottom.toInt() + gap else hole.top.toInt() - gap - placeable.height
                        placeable.place(0, y.coerceIn(minY, (maxY - placeable.height).coerceAtLeast(minY)))
                    }
                },
        )
    }
}

/** Dims everything but [hole], a rounded rectangle up to [maxRadius] round. Needs an offscreen layer. */
private fun Modifier.drawBehindHole(scrim: Color, hole: Rect, maxRadius: Float) = drawBehind {
    drawRect(scrim)
    val radius = min(hole.height / 2, maxRadius)
    drawRoundRect(
        color = Color.Transparent,
        topLeft = hole.topLeft,
        size = Size(hole.width, hole.height),
        cornerRadius = CornerRadius(radius, radius),
        blendMode = BlendMode.Clear,
    )
}

@Composable
private fun TourCard(
    step: TourStep,
    body: StringResource,
    number: Int,
    count: Int,
    onNext: () -> Unit,
    onSkip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val title = stringResource(step.title)
    Surface(
        modifier = modifier.semantics {
            paneTitle = title
            liveRegion = LiveRegionMode.Polite
        },
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 6.dp,
    ) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 12.dp, top = 16.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = stringResource(MR.strings.neiro_tour_step_count, number, count),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(text = title, style = MaterialTheme.typography.titleLarge)
            Text(
                text = stringResource(body),
                modifier = Modifier.padding(end = 8.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val last = number == count
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                if (!last) {
                    TextButton(onClick = onSkip) { Text(stringResource(MR.strings.neiro_tour_skip)) }
                }
                Button(onClick = onNext) {
                    Text(stringResource(if (last) MR.strings.neiro_tour_done else MR.strings.onboarding_action_next))
                }
            }
        }
    }
}
