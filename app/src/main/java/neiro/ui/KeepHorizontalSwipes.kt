package neiro.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity

/**
 * Keeps a horizontal swipe that starts on this row (chips, a carousel) to the row, past its ends too, so it doesn't
 * move the home screen's tabs.
 */
fun Modifier.keepHorizontalSwipes(): Modifier = nestedScroll(KeepHorizontal)

private object KeepHorizontal : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) =
        Offset(available.x, 0f)

    override suspend fun onPostFling(consumed: Velocity, available: Velocity) = Velocity(available.x, 0f)
}
