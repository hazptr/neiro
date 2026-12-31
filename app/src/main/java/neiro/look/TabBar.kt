package neiro.look

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.ui.home.DownloadsRoute
import eu.kanade.tachiyomi.ui.home.HomeRoute
import eu.kanade.tachiyomi.ui.home.TopLevelRoute
import neiro.look.line.lineThings
import tachiyomi.presentation.core.i18n.stringResource
import kotlin.math.roundToInt

/** What is new in a tab: how many ([label] says of what), 0 for a dot. */
@Immutable
internal data class TabMark(val count: Int = 0, val label: String? = null)

/** The app's places, for the bar at the foot or the side. */
internal class LookBar(
    val tabs: List<TopLevelRoute>,
    val title: (TopLevelRoute) -> StringResource,
    val selectedIndex: Int,
    /** Where a swipe over the pages has got between the tabs, null when there is none; read while moving. */
    val swiped: () -> Float?,
    val mark: @Composable (TopLevelRoute) -> TabMark?,
    val metrics: BarMetrics,
    /** The tab shown has its name beside it, where it fits. */
    val named: Boolean,
    val onClick: (TopLevelRoute) -> Unit,
    /** Null where holding does nothing. */
    val hold: (TopLevelRoute) -> Hold?,
    /** How far the actions for what is picked have its place; read while drawing. */
    val picking: () -> Float = { 0f },
) {
    val selected: Int get() = selectedIndex.coerceAtLeast(0)
}

/** A tab was picked, which the app hasn't gone to yet. */
private class Going(private val from: Int, val to: Int) {
    fun isFrom(selected: Int) = from == selected
}

/** The tab shown takes what its name needs, the others share the rest; the look draws what they stand on. */
@Composable
internal fun TabBar(bar: LookBar, modifier: Modifier = Modifier) {
    val look = appLook
    val style = look.barStyle(bar.metrics)
    BoxWithConstraints(
        modifier = modifier.fillMaxWidth().padding(horizontal = style.margin, vertical = style.padding),
        contentAlignment = Alignment.Center,
    ) {
        val room = min(maxWidth, style.maxWidth)
        // What goes to a tab stays the same while others change, so it isn't composed again for them
        val latest by rememberUpdatedState(bar)
        val marks = bar.tabs.map { bar.mark(it) }
        val sizes = barSizes(bar, marks, room, style)
        // The mark goes at once, the page may take a moment to open
        val going = remember(bar.tabs) { mutableStateOf<Going?>(null) }
        SideEffect { if (going.value?.isFrom(bar.selected) == false) going.value = null }
        val shownTab = { going.value?.takeIf { it.isFrom(latest.selected) }?.to ?: latest.selected }
        val finger = remember { mutableStateOf<Float?>(null) }
        val goal by rememberUpdatedState {
            val shown = shownTab()
            val pulled = finger.value
            val swiped = latest.swiped()
            when {
                pulled != null -> BarGoal(sizes, sizes.at(pulled, shown), shown.toFloat(), BarPull.FINGER)
                swiped != null -> BarGoal(sizes, swiped, swiped, BarPull.SWIPE)
                else -> BarGoal(sizes, shown.toFloat(), shown.toFloat())
            }
        }
        val slide = lookMotion
        val motion = remember(sizes.room, sizes.count, slide) { BarMotion(goal(), slide) }
        LaunchedEffect(motion) { motion.run { goal() } }
        val held = remember { derivedStateOf { finger.value != null } }
        // Laid out where they will be; on the way there they are only drawn elsewhere
        val rest by remember(sizes, going) {
            derivedStateOf { sizes.place(shownTab().toFloat()) }
        }
        val near = remember { derivedStateOf { goal().at.roundToInt() } }
        val open = { index: Int ->
            going.value = Going(from = latest.selected, to = index)
            latest.onClick(latest.tabs[index])
        }
        val haptic = LocalHapticFeedback.current
        Row(
            Modifier
                .width(room)
                .height(style.height)
                .slideAlong(
                    holds = { x -> bar.hold(bar.tabs[sizes.at(x, bar.selected).roundToInt()]) != null },
                    onMove = { x ->
                        val before = near.value
                        finger.value = x
                        if (x != null && near.value != before) {
                            haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        }
                    },
                    onEnd = { x ->
                        val shown = shownTab()
                        val index = sizes.at(x, shown).roundToInt()
                        if (index != shown) open(index)
                    },
                )
                .then(look.barTrack({ motion.spots }) { look.sunk(bar.picking()) })
                .selectableGroup(),
        ) {
            bar.tabs.forEachIndexed { index, tab ->
                key(tab) {
                    val hold = bar.hold(tab)
                    Tab(
                        tab = tab,
                        title = stringResource(bar.title(tab)),
                        index = index,
                        isSelected = index == bar.selectedIndex,
                        mark = marks[index],
                        metrics = bar.metrics,
                        sunk = { look.sunk(latest.picking()) },
                        holdLabel = hold?.label,
                        onHold = { latest.hold(tab)?.run?.invoke() },
                        style = style,
                        name = with(LocalDensity.current) { sizes.name(index).toDp() },
                        rest = { rest },
                        spots = { motion.spots },
                        isNear = { near.value == index },
                        isHeld = { held.value },
                        onClick = { open(index) },
                    )
                }
            }
        }
    }
}

@Composable
private fun barSizes(bar: LookBar, marks: List<TabMark?>, room: Dp, style: BarStyle): BarSizes {
    val icon = bar.metrics.icon
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val names = bar.tabs.mapIndexed { index, tab ->
        if (!bar.named) return@mapIndexed null
        val title = stringResource(bar.title(tab))
        val width = measurer.measure(title, labelStyle(bar.metrics, title), maxLines = 1).size.width
        with(density) { width.toDp() } + nameGap(marks[index] != null) + 1.dp
    }
    return remember(room, icon, style.beside, names, density) {
        val widths = names.map { TabWidths.of(room, names.size, icon + style.beside, it) }
        with(density) {
            BarSizes(
                room = room.toPx(),
                icon = icon.toPx(),
                picked = FloatArray(names.size) { widths[it].picked.toPx() },
                names = FloatArray(names.size) { i -> names[i]?.takeIf { widths[i].named }?.toPx() ?: 0f },
            )
        }
    }
}

@Composable
private fun labelStyle(metrics: BarMetrics, title: String): TextStyle = appLook.fitted(metrics.label, title)

private fun nameGap(badge: Boolean): Dp = if (badge) 16.dp else 8.dp

/**
 * Reports a finger that moves along the bar, in pixels from the start, wherever it goes up or down, and null once it is
 * gone; [onEnd] where it was let go. A finger that rests on a tab that [holds] something does that instead.
 */
@Composable
private fun Modifier.slideAlong(
    holds: (Float) -> Boolean,
    onMove: (Float?) -> Unit,
    onEnd: (Float) -> Unit,
): Modifier {
    val latest by rememberUpdatedState(Triple(holds, onMove, onEnd))
    val direction = LocalLayoutDirection.current
    return pointerInput(direction) {
        fun from(at: Offset): Float = if (direction == LayoutDirection.Ltr) at.x else size.width - at.x
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val time = if (latest.first(from(down.position))) viewConfiguration.longPressTimeoutMillis else NO_END
            val moved = withTimeoutOrNull(time) {
                awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
            } ?: return@awaitEachGesture
            var at = from(moved.position)
            latest.second(at)
            try {
                val isLetGo = drag(moved.id) {
                    it.consume()
                    at = from(it.position)
                    latest.second(at)
                }
                if (isLetGo) latest.third(at)
            } finally {
                latest.second(null)
            }
        }
    }
}

@Composable
private fun Tab(
    tab: TopLevelRoute,
    title: String,
    index: Int,
    isSelected: Boolean,
    mark: TabMark?,
    metrics: BarMetrics,
    /** How far it makes way for the actions. */
    sunk: () -> Float,
    /** Null where holding does nothing. */
    holdLabel: String?,
    onHold: () -> Unit,
    style: BarStyle,
    /** Its space beside the icon, 0 without. */
    name: Dp,
    rest: () -> BarSpots,
    spots: () -> BarSpots,
    /** Whether the mark is at it, or on the way to it. */
    isNear: () -> Boolean,
    /** Whether a finger drags the mark. */
    isHeld: () -> Boolean,
    onClick: () -> Unit,
) {
    val touches = remember { MutableInteractionSource() }
    val iconShare = { spots().run { content(index).let { covered(it, it + icon) } } }
    val fills by rememberUpdatedState { isNear() && iconShare() > 0.5f }
    val isFilled by remember { derivedStateOf { fills() } }
    Box(
        modifier = Modifier
            .layout { measurable, constraints ->
                val at = rest()
                val w = at.start(index + 1).roundToInt() - at.start(index).roundToInt()
                val placeable = measurable.measure(constraints.copy(minWidth = w, maxWidth = w))
                layout(w, placeable.height) { placeable.place(0, 0) }
            }
            .fillMaxHeight()
            .semantics { selected = isSelected }
            .combinedClickable(
                interactionSource = touches,
                indication = null,
                role = Role.Tab,
                onLongClickLabel = holdLabel,
                onLongClick = onHold.takeIf { holdLabel != null },
                onClick = onClick,
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        // The ripple would outlast the press that a drag ends
        if (!isHeld()) Spacer(Modifier.matchParentSize().clip(style.press).indication(touches, ripple()))
        val toEnd = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1 else -1
        Row(
            modifier = Modifier.graphicsLayer {
                alpha = lineThings(sunk())
                // Whole pixels, or the text blurs
                translationX =
                    (spots().content(index).roundToInt() - rest().start(index).roundToInt()) * toEnd.toFloat()
            },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BadgedBox(badge = { if (mark != null) NewBadge(mark, isInverted = isFilled && style.hasAccentMark) }) {
                val painter = lookIcon(tab.icon, isFilled)?.let { rememberVectorPainter(it) }
                    ?: tab.options(isFilled).icon
                // Icon with a moving tint makes a new layer for each frame, which can miss the frame it is for
                Spacer(
                    Modifier
                        .size(metrics.icon)
                        .semantics {
                            contentDescription = title
                            role = Role.Image
                        }
                        .drawBehind {
                            val tint = ColorFilter.tint(lerp(style.other, style.picked, iconShare()))
                            with(painter) { draw(size, colorFilter = tint) }
                        },
                )
            }
            if (name > 0.dp) {
                BasicText(
                    text = title,
                    modifier = Modifier
                        .layout { measurable, constraints ->
                            val placeable = measurable.measure(Constraints(maxHeight = constraints.maxHeight))
                            layout(0, placeable.height) {
                                placeable.place(if (layoutDirection == LayoutDirection.Ltr) 0 else -placeable.width, 0)
                            }
                        }
                        .graphicsLayer { alpha = (spots().name(index) / name.toPx()).coerceIn(0f, 1f) }
                        .drawWithContent {
                            val open = spots().name(index)
                            val from = if (layoutDirection == LayoutDirection.Ltr) 0f else size.width - open
                            clipRect(left = from, right = from + open) { this@drawWithContent.drawContent() }
                        }
                        .padding(start = nameGap(mark != null))
                        .clearAndSetSemantics {},
                    color = {
                        val share = spots().run { (content(index) + icon).let { covered(it, it + name(index)) } }
                        lerp(style.other, style.picked, share)
                    },
                    style = labelStyle(metrics, title),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

/** How many are new, or a dot: in the accent, like everywhere, or [isInverted] on something in the accent. */
@Composable
internal fun NewBadge(mark: TabMark, modifier: Modifier = Modifier, isInverted: Boolean = false) {
    val colors = lookColors
    val count: (@Composable RowScope.() -> Unit)? = if (mark.count == 0) {
        null
    } else {
        {
            val said = Modifier.semantics { mark.label?.let { contentDescription = it } }
            Text(grouped(mark.count), said.asHighAs(LocalTextStyle.current))
        }
    }
    Badge(
        modifier = modifier,
        containerColor = if (isInverted) colors.onAccent else colors.accent,
        contentColor = if (isInverted) colors.accent else colors.onAccent,
        content = count,
    )
}

private val TopLevelRoute.icon: LookIcon
    get() = when (this) {
        HomeRoute -> LookIcon.HOME
        TopLevelRoute.Library -> LookIcon.LIBRARY
        TopLevelRoute.Updates -> LookIcon.UPDATES
        TopLevelRoute.History -> LookIcon.HISTORY
        TopLevelRoute.Browse -> LookIcon.BROWSE
        TopLevelRoute.More -> LookIcon.MORE
        DownloadsRoute -> LookIcon.DOWNLOAD
    }

/** The mark at rest in a tab [side] wider and as high: what a touch on it fills. */
internal data class MarkShape(private val side: Dp, private val height: Dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        with(density) {
            val half = height.toPx() / 2
            val middle = size.height / 2
            val mark = Rect(side.toPx(), middle - half, size.width - side.toPx(), middle + half)
            Outline.Rounded(RoundRect(mark, CornerRadius(half)))
        }
}

private const val NO_END = Long.MAX_VALUE
