package neiro.track

import android.os.SystemClock
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput

/** The finger on a screen where a tray may come up by itself: it isn't surprised, and presses nothing that moves. */
@Stable
class Touches {
    /** How often one came down. */
    var count = 0
        private set
    var isDown by mutableStateOf(false)
        private set

    private var isMoving = false
    private var movedAt = 0L

    /** Goes on what the tray is in. A drag that starts while it [moves] still scrolls. */
    val on: Modifier = Modifier.pointerInput(this) {
        awaitPointerEventScope {
            while (true) {
                val changes = awaitPointerEvent(PointerEventPass.Initial).changes
                val down = changes.firstOrNull { it.changedToDownIgnoreConsumed() }
                heard(isDown = changes.any { it.pressed }, isNew = down != null)
                if (down == null) continue
                if (isMoving || SystemClock.uptimeMillis() - movedAt < SETTLE_MS) down.consume()
            }
        }
    }

    internal fun heard(isDown: Boolean, isNew: Boolean) {
        this.isDown = isDown
        if (isNew) count++
    }

    /** Whether the page is at its top and nobody touched it since [count] was [since]. */
    fun isUntouched(since: Int, scrolled: Float) = count == since && !isDown && scrolled == 0f

    /** Runs [block], which moves what is on the screen. */
    suspend fun moves(block: suspend () -> Unit) {
        isMoving = true
        try {
            block()
        } finally {
            isMoving = false
            movedAt = SystemClock.uptimeMillis()
        }
    }

    private companion object {
        const val SETTLE_MS = 50
    }
}
