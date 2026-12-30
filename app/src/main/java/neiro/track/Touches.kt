package neiro.track

import android.os.SystemClock
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ViewConfiguration

/**
 * The finger on a screen where a tray may come up by itself: it isn't surprised, and presses nothing that moves. A tap
 * beside an open one is told [onTap]. The screen [isScrolling], or not.
 */
@Stable
class Touches(private val isScrolling: () -> Boolean = { false }) {
    /** How often one came down. */
    var count = 0
        private set
    var isDown by mutableStateOf(false)
        private set

    private var isMoving = false
    private var movedAt = 0L

    /** Told of each tap as the finger goes up. Returns whether the tap does nothing else. */
    var onTap: () -> Boolean = { false }

    /** What may become a tap: where a finger came down, and when. */
    private var tap: Pair<Offset, Long>? = null

    /** Goes on what the tray is in. A drag that starts while it [moves] still scrolls. */
    val on: Modifier = Modifier.pointerInput(this) {
        awaitPointerEventScope {
            while (true) {
                val changes = awaitPointerEvent(PointerEventPass.Initial).changes
                val down = changes.firstOrNull { it.changedToDownIgnoreConsumed() }
                heard(isDown = changes.any { it.pressed }, isNew = down != null)
                val change = changes.singleOrNull()
                when {
                    down != null && (isMoving || SystemClock.uptimeMillis() - movedAt < SETTLE_MS) -> {
                        down.consume()
                        pressed(null)
                    }

                    // Two fingers don't tap
                    change == null -> pressed(null)

                    down != null -> pressed(change.position, change.uptimeMillis)

                    else -> {
                        val isTap = isTap(change.position, change.uptimeMillis, viewConfiguration)
                        if (change.changedToUpIgnoreConsumed() && isTap && onTap()) change.consume()
                    }
                }
            }
        }
    }

    /** Goes on the tray: a tap there is its own. The page hears of each finger first. */
    val onTray: Modifier = Modifier.pointerInput(this) {
        awaitPointerEventScope {
            while (true) {
                val changes = awaitPointerEvent(PointerEventPass.Initial).changes
                if (changes.any { it.changedToDownIgnoreConsumed() }) pressed(null)
            }
        }
    }

    /** A finger came down [at] a place where it may tap, or null. One that stops the page as it scrolls doesn't. */
    internal fun pressed(at: Offset?, now: Long = 0) {
        tap = if (at == null || isScrolling()) null else at to now
    }

    /** Whether the finger, now [at] a place, still taps: it didn't scroll, nor hold what is under it. */
    internal fun isTap(at: Offset, now: Long, limits: ViewConfiguration): Boolean {
        val (from, since) = tap ?: return false
        val isStill = (at - from).getDistance() <= limits.touchSlop && now - since < limits.longPressTimeoutMillis
        if (!isStill) tap = null
        return isStill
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
