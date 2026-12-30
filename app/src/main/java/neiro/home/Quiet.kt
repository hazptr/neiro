package neiro.home

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * When there is time for what isn't needed yet and would hold up a frame: nothing in the page this is [on] was touched or
 * moved for a while by [now], and [isIdle]. While that can't be, [untilInFront] waits.
 */
internal class Quiet(
    private val now: () -> Long,
    private val untilInFront: suspend () -> Unit,
    private val isIdle: () -> Boolean,
) {
    private val turn = Mutex()
    private var last = now()

    /** Goes on the page. */
    val on: Modifier = Modifier
        .pointerInput(this) {
            awaitPointerEventScope {
                while (true) {
                    val _ = awaitPointerEvent(PointerEventPass.Initial)
                    stir()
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

    /** Does one [work] after another, each once it is quiet. */
    suspend fun then(work: suspend () -> Unit) = turn.withLock {
        while (true) {
            if (!isIdle()) {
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

    private companion object {
        const val LONG_MS = 600L
        const val LOOK_MS = 100L
    }
}
