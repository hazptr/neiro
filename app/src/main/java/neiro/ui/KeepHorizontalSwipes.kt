package neiro.ui

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Velocity

/**
 * Keeps a horizontal swipe that starts on this row (chips, a carousel) to the row, past its ends too, so it doesn't
 * move the home screen's tabs.
 */
fun Modifier.keepHorizontalSwipes(): Modifier = nestedScroll(KeepHorizontal)

/** As above for a row with [state], but only while it has something to scroll to: else the swipe is the tabs'. */
@Composable
fun Modifier.keepHorizontalSwipes(state: ScrollableState): Modifier =
    if (state.canScrollForward || state.canScrollBackward) keepHorizontalSwipes() else this

/**
 * For a row as wide as the page: a swipe that moved the row ends with it, one that starts where the row can't go on is
 * the tabs'.
 */
@Composable
fun Modifier.keepOwnSwipes(): Modifier {
    val own = remember { OwnSwipes() }
    return pointerInput(own) {
        awaitEachGesture {
            val _ = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            own.moved = false
        }
    }.nestedScroll(own)
}

private class OwnSwipes : NestedScrollConnection {
    var moved = false

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (consumed.x != 0f) moved = true
        return if (moved) Offset(available.x, 0f) else Offset.Zero
    }

    override suspend fun onPostFling(consumed: Velocity, available: Velocity) =
        if (moved) Velocity(available.x, 0f) else Velocity.Zero
}

private object KeepHorizontal : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) =
        Offset(available.x, 0f)

    override suspend fun onPostFling(consumed: Velocity, available: Velocity) = Velocity(available.x, 0f)
}
