package neiro.device

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.test.platform.app.InstrumentationRegistry

/** A finger at [x] and [y], [at] milliseconds after the start. It [lifts] there, or is down. */
internal class Touch(val at: Long, val x: Float, val y: Float, val lifts: Boolean = false)

/** A finger that comes down [at] this time and goes [from] one height to another in [lasts] milliseconds. */
internal fun swipe(at: Long, x: Float, from: Float, to: Float, lasts: Long): List<Touch> =
    (0..lasts step 8).map { Touch(at + it, x, from + (to - from) * it / lasts) } +
        Touch(at + lasts, x, to, lifts = true)

/**
 * Plays [touches] of one finger at their times, which UI Automator's own gestures can't. False if one came or went too late,
 * so that the app may have seen something else.
 */
internal fun play(touches: List<Touch>): Boolean {
    val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
    val start = SystemClock.uptimeMillis() + 50
    var down: Long? = null
    var inTime = true
    for (touch in touches) {
        val time = start + touch.at
        SystemClock.sleep(maxOf(0, time - SystemClock.uptimeMillis()))
        val action = when {
            touch.lifts -> MotionEvent.ACTION_UP
            down == null -> MotionEvent.ACTION_DOWN
            else -> MotionEvent.ACTION_MOVE
        }
        val event = MotionEvent.obtain(down ?: time, time, action, touch.x, touch.y, 0)
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        // Android lets go of a lift at once and waits for the screen after it. Before a new touch it waits first, for a
        // frame or two
        if (touch.lifts) inTime = inTime && SystemClock.uptimeMillis() - time <= 10
        check(automation.injectInputEvent(event, false))
        if (down == null) inTime = inTime && SystemClock.uptimeMillis() - time <= 50
        down = if (touch.lifts) null else event.downTime
        event.recycle()
    }
    return inTime
}
