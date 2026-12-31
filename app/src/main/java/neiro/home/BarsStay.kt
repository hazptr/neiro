package neiro.home

import android.view.accessibility.AccessibilityManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.core.content.getSystemService
import neiro.look.BarScroll
import neiro.look.ShowOn
import tachiyomi.presentation.core.util.collectAsState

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
