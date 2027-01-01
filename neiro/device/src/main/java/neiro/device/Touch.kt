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
 * Plays [touches] of one finger at their times, which UI Automator's own gestures can't. False if the finger came down too
 * late once, so that the app may have seen something else.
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
        check(automation.injectInputEvent(event, false))
        // Android holds it back for a frame or two. A faulty reader still zoomed with up to 160 ms, and no longer did with 200
        if (down == null && SystemClock.uptimeMillis() - time > 100) inTime = false
        down = if (touch.lifts) null else event.downTime
        event.recycle()
    }
    return inTime
}
