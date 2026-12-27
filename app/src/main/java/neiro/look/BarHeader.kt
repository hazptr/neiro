package neiro.look

import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.getSystemService
import neiro.home.HomePreferences
import neiro.story.clockHeight
import tachiyomi.presentation.core.util.collectAsState
import kotlin.math.roundToInt

/** Whether bars never go with a list: the user has it so, or finds his way by TalkBack or a keyboard. */
@Composable
internal fun barsStay(): Boolean {
    val hides by HomePreferences.instance.hideBars.collectAsState()
    return !hides || LocalInputModeManager.current.inputMode == InputMode.Keyboard || isTouchExplored()
}

@Composable
private fun isTouchExplored(): Boolean {
    val context = LocalContext.current
    val manager = remember { context.getSystemService<AccessibilityManager>() } ?: return false
    var isOn by remember { mutableStateOf(manager.isTouchExplorationEnabled) }
    DisposableEffect(manager) {
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { isOn = it }
        manager.addTouchExplorationStateChangeListener(listener)
        onDispose { manager.removeTouchExplorationStateChangeListener(listener) }
    }
    return isOn
}

/** The bars of a page that isn't a tab, as they were left; there again when it lists something else, by [listed]. */
@Composable
fun rememberBarScroll(vararg listed: Any?): BarScroll {
    val saver =
        listSaver<BarScroll, Float>({ it.save() }, { (gone, foot, scrolled) -> BarScroll(gone, foot, scrolled) })
    val bars = rememberSaveable(saver = saver) { BarScroll() }
    bars.Settle(barsStay())
    bars.ShowOn(*listed)
    return bars
}

/** Brings them back when one of [listed] changes, not when the page itself comes back. */
@Composable
internal fun BarScroll.ShowOn(vararg listed: Any?) {
    val now = listed.contentHashCode()
    var before by rememberSaveable { mutableIntStateOf(now) }
    LaunchedEffect(this, now) {
        if (before == now) return@LaunchedEffect
        before = now
        show()
    }
}

/** [content], a page's top bar, as the header that goes with its list. */
fun BarScroll.header(
    content: @Composable (TopAppBarScrollBehavior) -> Unit,
): @Composable (TopAppBarScrollBehavior) -> Unit = { behavior ->
    Box(Modifier.goesUp(this, clockHeight())) { content(behavior) }
}

/**
 * Moves what this is on up as far as the header of [bars] is gone: behind the clock's strip, [clock] high, under which
 * the list then fades out. The room it takes stays the same, so nothing jumps.
 */
@Composable
internal fun Modifier.goesUp(bars: BarScroll?, clock: Dp): Modifier {
    if (bars == null) return this
    val ground = lookColors.bg
    val top = with(LocalDensity.current) { clock.roundToPx() }
    return onSizeChanged { bars.height = it.height - top }
        .drawWithContent {
            if (bars.headerGone().roundToInt() == 0) return@drawWithContent drawContent()
            val foot = top + FADE.toPx()
            val fade = Brush.verticalGradient(top / foot to ground, 1f to Color.Transparent, endY = foot)
            drawRect(fade, size = Size(size.width, foot))
            clipRect(top = top.toFloat()) { this@drawWithContent.drawContent() }
        }
        .layout { measurable, constraints ->
            val header = measurable.measure(constraints)
            layout(header.width, header.height) { header.place(0, -bars.headerGone().roundToInt()) }
        }
}

/** How far under the clock a list fades out. */
private val FADE = 16.dp
