package neiro.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import neiro.look.TabSeenEffect

internal class PageFoot(val activity: Any?, val height: () -> Int)

/** What messages stand on, on the pages there are. */
internal val pageFeet = mutableListOf<PageFoot>()

/** While this is on a page its messages are [height] px over its foot at least. */
@Composable
internal fun MessagesOver(height: () -> Int) {
    val activity = LocalActivity.current
    val latest by rememberUpdatedState(height)
    // Not a tab out of sight
    TabSeenEffect(activity) {
        val foot = PageFoot(activity) { latest() }
        pageFeet += foot
        onDispose { pageFeet -= foot }
    }
}

/** Goes on what lies over a page's foot while it [isThere]: messages are over it, also on its way in. */
@Composable
internal fun messagesOverThis(isThere: Boolean = true): Modifier {
    val height = remember { mutableIntStateOf(0) }
    MessagesOver { if (isThere) height.intValue else 0 }
    return Modifier.onGloballyPositioned {
        height.intValue = it.findRootCoordinates().size.height - it.positionInRoot().y.toInt()
    }
}
