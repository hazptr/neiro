package neiro.home

import android.os.SystemClock
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.util.fastAny
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import eu.kanade.tachiyomi.ui.home.TopLevelRoute
import eu.kanade.tachiyomi.util.system.DeviceUtil
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * When there is time for what isn't needed yet and would hold up a frame: nothing in what this is [on] was touched, moved
 * or typed in for a while by [now], and [isIdle]. While that can't be, [untilInFront] waits.
 */
internal class Quiet(
    private val now: () -> Long,
    private val untilInFront: suspend () -> Unit,
    private val isIdle: () -> Boolean,
) {
    private val turn = Mutex()
    private var last = now()

    /** A finger may rest where it is. */
    private var isTouched = false

    /** Something has the keyboard, or may get it. */
    private var hasFocus = false

    /** Goes on the page and the bar. */
    val on: Modifier = Modifier
        .onFocusChanged { focus(it.hasFocus) }
        .pointerInput(this) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    touch(isDown = event.changes.fastAny { it.pressed })
                }
            }
        }
        .nestedScroll(
            object : NestedScrollConnection {
                override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                    stir()
                    return Offset.Zero
                }
            },
        )

    fun stir() {
        last = now()
    }

    fun touch(isDown: Boolean) {
        isTouched = isDown
        stir()
    }

    fun focus(hasFocus: Boolean) {
        this.hasFocus = hasFocus
        stir()
    }

    /** Does one [work] after another, each once it is quiet. */
    suspend fun then(work: suspend () -> Unit) = turn.withLock {
        while (true) {
            if (isTouched || hasFocus || !isIdle()) {
                untilInFront()
                stir()
                delay(LOOK_MS)
                continue
            }
            val left = last + LONG_MS - now()
            if (left <= 0) break
            delay(left)
        }
        work()
    }

    internal companion object {
        private const val LONG_MS = 600L
        private const val LOOK_MS = 100L

        /**
         * Whether [tab] may be built before anyone goes to it. Not one that [wasBuilt] and is gone, as after a series was
         * opened: it comes back with what was open in it, a dialog or a tray that asks its source. Not Browse, which asks
         * the stores and loads their icons. And not on a device [isLowOnMemory], where each tab built stays.
         */
        fun goesAhead(tab: TopLevelRoute, wasBuilt: Boolean, isLowOnMemory: Boolean): Boolean =
            !wasBuilt && !isLowOnMemory && tab != TopLevelRoute.Browse
    }
}

/** The [Quiet] of the tabs' [pages]; none while [isBusy] or a window is over them. */
@Composable
internal fun rememberQuiet(
    pages: List<TopLevelRoute>,
    state: PagerState,
    turn: TabTurn,
    isBusy: Boolean,
): Quiet {
    val app = LocalLifecycleOwner.current.lifecycle
    val window = LocalWindowInfo.current
    val latestPages by rememberUpdatedState(pages)
    val latestIsBusy by rememberUpdatedState(isBusy)
    return remember(state, turn, app, window) {
        val untilInFront: suspend () -> Unit = {
            val _ = app.currentStateFlow.first { it == Lifecycle.State.RESUMED }
        }
        Quiet(SystemClock::uptimeMillis, untilInFront) {
            app.currentState == Lifecycle.State.RESUMED && window.isWindowFocused && !latestIsBusy &&
                turn.isWhole(latestPages.getOrNull(state.settledPage)) && !state.isScrollInProgress
        }
    }
}

@Composable
internal fun rememberIsLowOnMemory(): Boolean {
    val context = LocalContext.current
    return remember { DeviceUtil.isLowRamDevice(context) }
}
