package neiro.selection

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import kotlinx.coroutines.flow.first
import neiro.look.BarStyle
import neiro.look.appLook
import neiro.look.lookMotion
import neiro.ui.LocalFloatingBarInsets

/**
 * The tabs at the screen's foot, which the actions for what is picked take the place of: how high that is, what is under
 * the screen's foot included, and how far the tabs have [gone] with a scroll. All read while laying out or drawing.
 */
internal class TabsPlace(val style: BarStyle, val height: () -> Int, val gone: () -> Float)

/** Null where there are no tabs at the foot. */
internal val LocalTabsPlace = compositionLocalOf<TabsPlace?> { null }

/** How far the actions for what is picked are there, 0 to 1; whatever they take the place of goes by the same. */
@Composable
internal fun rememberPicking(isOn: Boolean): State<Float> =
    animateFloatAsState(if (isOn) 1f else 0f, lookMotion.pick(isOn), label = "picking")

/**
 * Where the actions for what is [picked] stand: in the tabs' place or a page's foot, as high as what was there. They are
 * whole from the first frame, the look only uncovers them. They stay, untouchable, until they are out of sight.
 */
@Composable
internal fun <T : Any> ActionGround(
    picked: T?,
    modifier: Modifier = Modifier,
    content: @Composable (T, tabs: TabsPlace?) -> Unit,
) {
    val isOn = picked != null
    val part = rememberPicking(isOn)
    var isThere by remember { mutableStateOf(isOn) }
    LaunchedEffect(isOn) {
        if (!isOn) {
            snapshotFlow { part.value }.first { it == 0f }
            // The tabs hear of it later
            repeat(LATE_FRAMES) { withFrameNanos {} }
        }
        isThere = isOn
    }
    val last = remember { Last<T>() }
    if (picked != null) last.value = picked
    val shown = last.value
    if (shown == null || !(isOn || isThere)) return
    val tabs = LocalTabsPlace.current
    val floats = tabs?.style?.floats == true
    Box(
        modifier
            .fillMaxWidth()
            .untouched(!isOn)
            .then(if (tabs == null) Modifier else Modifier.asHighAs(tabs))
            .then(appLook.actionsCome(isUnder = { tabs != null && tabs.gone() == 0f }, floats, part::value))
            // What is behind takes no taps through it
            .pointerInput(Unit) {}
            .windowInsetsPadding(
                WindowInsets.navigationBars.union(WindowInsets.displayCutout)
                    .only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
            ),
    ) { content(shown, tabs) }
}

private class Last<T>(var value: T? = null)

/** As high as the [tabs], at the foot of all the page leaves free there. */
@Composable
private fun Modifier.asHighAs(tabs: TabsPlace): Modifier {
    val free = LocalFloatingBarInsets.current
    val density = LocalDensity.current
    return layout { measurable, constraints ->
        val high = tabs.height()
        val bar = measurable.measure(constraints.copy(minHeight = high, maxHeight = high))
        val all = maxOf(free.getBottom(density), high)
        layout(bar.width, all) { bar.place(0, all - high) }
    }
}

/**
 * While this [isOn] it is only seen, for what goes out of sight: a touch gets what lies under it, and a screen reader
 * doesn't find it. It is placed far off the screen and drawn where it was.
 */
internal fun Modifier.untouched(isOn: Boolean): Modifier {
    if (!isOn) return this
    return clearAndSetSemantics {}
        .drawWithContent { translate(left = FAR.toFloat()) { this@drawWithContent.drawContent() } }
        .layout { measurable, constraints ->
            val placeable = measurable.measure(constraints)
            layout(placeable.width, placeable.height) { placeable.place(-FAR, 0) }
        }
}

private const val LATE_FRAMES = 2
private const val FAR = 20_000
