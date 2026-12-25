package neiro.look

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import eu.kanade.tachiyomi.ui.home.DownloadsRoute
import eu.kanade.tachiyomi.ui.home.HomeRoute
import eu.kanade.tachiyomi.ui.home.TopLevelRoute
import kotlin.math.abs

/** What is new in a tab: how many ([label] says of what), 0 for a dot. */
@Immutable
internal class TabMark(val count: Int = 0, val label: String? = null)

/** The app's places, for the bar at the foot or the side. */
internal class LookBar(
    val tabs: List<TopLevelRoute>,
    val selectedIndex: Int,
    val mark: @Composable (TopLevelRoute) -> TabMark?,
    val metrics: BarMetrics,
    /** The tab shown has its name beside it, where it fits. */
    val named: Boolean,
    val onClick: (TopLevelRoute) -> Unit,
    /** Null where a long press does nothing. */
    val onLongClick: (TopLevelRoute) -> (() -> Unit)?,
)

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
        val widths = TabWidths.of(room, bar.tabs.size, bar.metrics.icon + style.beside, nameWidth(bar))
        val at = animateFloatAsState(bar.selectedIndex.toFloat(), move(), label = "tab")
        val picked = animateDpAsState(widths.picked, move(), label = "tabWidth")
        val density = LocalDensity.current
        // Read when laid out and drawn, so the bar moves without being composed again
        val spots = {
            val shown = picked.value
            val others = (room - shown) / (bar.tabs.size - 1).coerceAtLeast(1)
            with(density) { BarSpots(at.value, shown.toPx(), others.toPx(), bar.tabs.size, bar.metrics.icon.toPx()) }
        }
        Row(
            Modifier
                .width(room)
                .height(style.height)
                .then(look.barTrack(spots))
                .selectableGroup(),
        ) {
            bar.tabs.forEachIndexed { index, tab ->
                key(tab) { Tab(bar, tab, index == bar.selectedIndex, widths.named, style) { spots().width(index) } }
            }
        }
    }
}

/** The name of the tab shown and its space; null when names are off. */
@Composable
private fun nameWidth(bar: LookBar): Dp? {
    val tab = bar.tabs.getOrNull(bar.selectedIndex)?.takeIf { bar.named } ?: return null
    val title = tab.options(true).title
    val width = rememberTextMeasurer().measure(title, labelStyle(bar, title), maxLines = 1).size.width
    return with(LocalDensity.current) { width.toDp() } + nameGap(bar.mark(tab) != null) + 1.dp
}

@Composable
private fun labelStyle(bar: LookBar, title: String): TextStyle = appLook.fitted(bar.metrics.label, title)

private fun nameGap(badge: Boolean): Dp = if (badge) 16.dp else 8.dp

@Composable
private fun Tab(
    bar: LookBar,
    tab: TopLevelRoute,
    selected: Boolean,
    named: Boolean,
    style: BarStyle,
    width: () -> Float,
) {
    val color by animateColorAsState(if (selected) style.picked else style.other, move(), label = "tabColor")
    val mark = bar.mark(tab)
    val title = tab.options(selected).title
    Row(
        modifier = Modifier
            .layout { measurable, constraints ->
                val w = width().toInt()
                val placeable = measurable.measure(constraints.copy(minWidth = w, maxWidth = w))
                layout(w, placeable.height) { placeable.place(0, 0) }
            }
            .fillMaxHeight()
            .semantics { this.selected = selected }
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(bounded = false, radius = 24.dp),
                role = Role.Tab,
                onLongClick = bar.onLongClick(tab),
                onClick = { bar.onClick(tab) },
            ),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BadgedBox(
            badge = {
                val scheme = MaterialTheme.colorScheme
                val colors = lookColors
                // New is the accent, like everywhere
                MaterialTheme(scheme.copy(error = colors.accent, onError = colors.onAccent)) {
                    if (mark != null) TabBadge(mark)
                }
            },
        ) {
            val size = Modifier.size(bar.metrics.icon)
            val own = lookIcon(tab.icon, selected)
            if (own != null) {
                Icon(own, contentDescription = title, modifier = size, tint = color)
            } else {
                Icon(tab.options(selected).icon, contentDescription = title, modifier = size, tint = color)
            }
        }
        if (selected && named) {
            Text(
                text = title,
                modifier = Modifier.padding(start = nameGap(mark != null)).clearAndSetSemantics {},
                color = color,
                style = labelStyle(bar, title),
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun TabBadge(mark: TabMark) {
    if (mark.count == 0) return Badge()
    Badge {
        Text(mark.count.toString(), Modifier.semantics { mark.label?.let { contentDescription = it } })
    }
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

/** The widths of a bar's tabs at rest: the one [picked], and without its name when that leaves the others too little. */
internal data class TabWidths(val picked: Dp, val named: Boolean) {

    companion object {
        /** A finger's width, or nearly, for a tab that isn't shown. */
        private val LEAST = 36.dp

        /** [icon] with the space at its sides; [name] is null without one. */
        fun of(room: Dp, count: Int, icon: Dp, name: Dp?): TabWidths {
            val others = LEAST * (count - 1)
            val share = room / count.coerceAtLeast(1)
            if (count == 1) return TabWidths(room, name != null)
            if (name != null && room - icon - name >= others) return TabWidths(maxOf(icon + name, share), true)
            return TabWidths(minOf(icon, share * 1.3f).coerceAtLeast(share), false)
        }
    }
}

/**
 * Where the tabs are, in pixels, with the mark at tab [at], between two while it moves. A tab gives up its width as
 * the mark leaves it for the next, so they always fill the bar.
 */
internal class BarSpots(val at: Float, val picked: Float, val other: Float, val count: Int, val icon: Float) {
    val from: Float get() = other * at
    val to: Float get() = from + picked

    fun width(index: Int): Float = other + (picked - other) * (1 - abs(index - at)).coerceAtLeast(0f)
}

private fun <T> move() = tween<T>(240, easing = CubicBezierEasing(0.2f, 0f, 0f, 1f))
