package neiro.tour

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.unit.dp
import dev.icerock.moko.resources.StringResource
import kotlinx.coroutines.delay
import mihon.core.metro.metroGraph
import neiro.home.HomeGraph
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import kotlin.math.min

/** The newest tour step's [TourStep.since]; a user who saw this version's tour sees nothing until it grows. */
private const val TOUR_VERSION = 1

/** One stop of the tour, in screen order. [since] is the tour version that added it. */
private enum class TourStep(
    val target: TourTarget,
    val title: StringResource,
    val body: StringResource,
    val since: Int,
) {
    Search(TourTarget.LibrarySearch, MR.strings.neiro_tour_search_title, MR.strings.neiro_tour_search, 1),
    Chips(TourTarget.CategoryChips, MR.strings.neiro_tour_chips_title, MR.strings.neiro_tour_chips, 1),
    TabBar(TourTarget.TabBar, MR.strings.neiro_floating_nav_bar, MR.strings.neiro_tour_tab_bar, 1),
    Settings(TourTarget.MoreTab, MR.strings.neiro_settings_title, MR.strings.neiro_tour_settings, 1),
}

/**
 * Walks through the features added since the tour the user last saw, once, by highlighting each on screen. Steps whose
 * part of the screen isn't shown (another tab, the classic library, no categories) are left out. Counts as
 * seen on Done, Skip or back. [swipe] picks the tab bar's text.
 */
@Composable
fun FeatureTour(swipe: Boolean) {
    val context = LocalContext.current
    val preferences = remember { context.metroGraph<HomeGraph>().homePreferences }
    var steps by remember { mutableStateOf<List<TourStep>>(emptyList()) }
    var index by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        val seen = preferences.tourVersion.get()
        if (seen >= TOUR_VERSION) return@LaunchedEffect
        // Lets the library load and lay out its bar and categories. A new install's onboarding opens over the home
        // screen within this wait and cancels it; the tour starts again when the home screen comes back.
        delay(1200)
        steps = TourStep.entries.filter { it.since > seen && TourTargets.bounds[it.target] != null }
    }

    val step = steps.getOrNull(index) ?: return
    val finish = {
        preferences.tourVersion.set(TOUR_VERSION)
        steps = emptyList()
    }
    BackHandler(onBack = finish)
    TourOverlay(
        step = step,
        body = if (step == TourStep.TabBar && !swipe) MR.strings.neiro_tour_tab_bar_no_swipe else step.body,
        number = index + 1,
        count = steps.size,
        onNext = { if (index == steps.lastIndex) finish() else index++ },
        onSkip = finish,
    )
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

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { origin = it.positionInWindow() }
            // Keeps taps and swipes off the screen under the tour
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent().changes.forEach { it.consume() }
                }
            }
            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
            .drawBehindHole(scrim, Rect(left, top, right, bottom), maxRadius),
    ) {
        val gap = with(density) { 16.dp.roundToPx() }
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
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints)
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        val below = (hole.top + hole.bottom) / 2 < constraints.maxHeight / 2
                        val y = if (below) hole.bottom.toInt() + gap else hole.top.toInt() - gap - placeable.height
                        placeable.place(0, y.coerceIn(0, (constraints.maxHeight - placeable.height).coerceAtLeast(0)))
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
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 6.dp,
    ) {
        Column(
            modifier = Modifier.padding(start = 20.dp, end = 12.dp, top = 16.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = stringResource(MR.strings.neiro_tour_step_count, number, count),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(text = stringResource(step.title), style = MaterialTheme.typography.titleLarge)
            Text(
                text = stringResource(body),
                modifier = Modifier.padding(end = 8.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            ) {
                if (number < count) {
                    TextButton(onClick = onSkip) { Text(stringResource(MR.strings.neiro_tour_skip)) }
                }
                Button(onClick = onNext) {
                    Text(
                        stringResource(
                            if (number <
                                count
                            ) {
                                MR.strings.onboarding_action_next
                            } else {
                                MR.strings.neiro_tour_done
                            },
                        ),
                    )
                }
            }
        }
    }
}
