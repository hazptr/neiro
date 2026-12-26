package neiro.tray

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp

/** What a tap on a cover asks for, by when it comes: a series opens in place, two quick ones are a double tap. */
class CoverTaps {

    /** The row went up from under the finger, to make room. */
    var lifted = false

    private var last: Pair<Long, Long>? = null

    enum class Tap { Opened, Closed, Twice }

    /** What a tap is that comes where the last one was: nothing special, the second of two, or nothing at all. */
    enum class Echo { None, Twice, Swallowed }

    /**
     * A tap on the cover of the series [id] at [now], in milliseconds, while [openId] is open. The second of two quick
     * ones comes on top of the first: waiting to see whether one comes would hold up every tray.
     */
    fun tap(id: Long, now: Long, openId: Long?): Tap {
        val again = last?.let { (last, at) -> last == id && now - at < DOUBLE_TAP } == true
        last = if (again) null else id to now
        return when {
            again -> Tap.Twice
            openId == id -> Tap.Closed
            else -> Tap.Opened
        }
    }

    /** What a tap at [now] is [near] the last one, [onCover] when the open series' row is still there. */
    fun echo(now: Long, near: Boolean, onCover: Boolean): Echo =
        last?.let { (_, at) -> echoOf(now - at, near, onCover, lifted) } ?: Echo.None

    companion object {
        private const val DOUBLE_TAP = 300L

        /** By then the row has stood still long enough to be seen. */
        private const val ECHO = 900L

        /** A tap [after] another is meant for the cover, if that went up ([lifted]) from under the finger. */
        internal fun echoOf(after: Long, near: Boolean, onCover: Boolean, lifted: Boolean): Echo = when {
            !lifted || !near || onCover || after > ECHO -> Echo.None
            after < DOUBLE_TAP -> Echo.Twice
            else -> Echo.Swallowed
        }
    }
}

/**
 * Goes on what holds the covers: a second tap meant for one that went up doesn't press what is there now, but is
 * the second of two, [onTwice]. [isOnCover] says whether the open series' row is at a height in it.
 */
internal fun Modifier.coverTaps(taps: CoverTaps, isOnCover: (y: Float) -> Boolean, onTwice: () -> Unit): Modifier =
    pointerInput(taps) {
        val near = 40.dp.toPx()
        var last = Offset.Unspecified
        awaitPointerEventScope {
            while (true) {
                val down = awaitPointerEvent(PointerEventPass.Initial).changes.singleOrNull() ?: continue
                if (!down.changedToDown()) continue
                val echo = taps.echo(
                    now = down.uptimeMillis,
                    near = last != Offset.Unspecified && (down.position - last).getDistance() < near,
                    onCover = isOnCover(down.position.y),
                )
                last = down.position
                if (echo == CoverTaps.Echo.None) continue
                // A drag from here still scrolls
                down.consume()
                if (echo == CoverTaps.Echo.Twice) onTwice()
            }
        }
    }
