package neiro.ui

import android.app.Activity
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import neiro.look.TabSeenEffect

private class Foot(val activity: Any?, val isOverOthers: Boolean, val height: () -> Int)

/** What messages stand on, on the pages there are. */
private val feet = mutableStateListOf<Foot>()

/** How high messages on [activity]'s page stand. */
internal fun messageFoot(activity: Activity?): Int = footOf(activity) { true }

/** How high over the foot of [activity]'s page a message that stays is, which has to go [messagesOverThis] itself. */
internal fun footUnderOthers(activity: Activity?): Int = footOf(activity) { !it.isOverOthers }

private inline fun footOf(activity: Activity?, isCounted: (Foot) -> Boolean): Int =
    feet.filter { it.activity === activity && isCounted(it) }.maxOfOrNull { it.height() } ?: 0

/** While this is on a page its messages are [height] px over its foot at least; [isOverOthers]: [footUnderOthers]. */
@Composable
internal fun MessagesOver(isOverOthers: Boolean = false, height: () -> Int) {
    val activity = LocalActivity.current
    val latest by rememberUpdatedState(height)
    // Not a tab out of sight
    TabSeenEffect(activity) {
        val foot = Foot(activity, isOverOthers) { latest() }
        feet += foot
        onDispose { feet -= foot }
    }
}

/** Goes on what lies over a page's foot while it [isThere]: messages are over it, also on its way in. */
@Composable
internal fun messagesOverThis(isThere: Boolean = true, isOverOthers: Boolean = false): Modifier {
    val height = remember { mutableIntStateOf(0) }
    MessagesOver(isOverOthers) { if (isThere) height.intValue else 0 }
    return Modifier.onGloballyPositioned {
        height.intValue = it.findRootCoordinates().size.height - it.positionInRoot().y.toInt()
    }
}
