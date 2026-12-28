package neiro.messages

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import android.widget.Toast
import androidx.core.content.getSystemService
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.Lifecycle
import eu.kanade.tachiyomi.ui.base.activity.BaseActivity
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import neiro.look.PageMove

/** Says what the app would say by Android's toasts, on whichever of its pages is in front ([MessageTurns]). */
internal class Messages private constructor(private val app: Application) :
    Message.Host,
    MessageScreen<BaseActivity>,
    Application.ActivityLifecycleCallbacks {
    // Posts, so what is said in one go with leaving a page is said after that
    private val scope = MainScope()
    private val turns = MessageTurns(scope, this, SystemClock::uptimeMillis)
    private val accessibility = app.getSystemService<AccessibilityManager>()
    private var window: MessageWindow? = null
    private var started = 0

    override fun say(message: Message) {
        scope.launch {
            val millis = if (message.duration == Toast.LENGTH_LONG) LONG_MS else SHORT_MS
            val left = accessibility?.getRecommendedTimeoutMillis(millis, AccessibilityManager.FLAG_CONTENT_TEXT)
            turns.say(Said(message, message.text, (left ?: millis).toLong(), message::showByAndroid))
        }
    }

    override fun cancel(message: Message) {
        scope.launch { turns.cancel(message) }
    }

    override fun show(page: BaseActivity, said: Said?): Boolean {
        if (window?.activity !== page) clear()
        if (said == null) {
            val _ = window?.say(null)
            return true
        }
        if (page.isFinishing || page.isDestroyed) return false
        val shown = window ?: MessageWindow(page, ::closeEmpty).also { window = it }
        if (!shown.say(said.text)) {
            clear()
            return false
        }
        if (!said.isReadOut) readOut(said.text)
        return true
    }

    private fun closeEmpty(gone: MessageWindow) {
        // Not in the middle of drawing it
        scope.launch { if (gone === window && gone.isEmpty) clear() }
    }

    override fun clear() {
        window?.close()
        window = null
    }

    /** As Android's toasts are by a screen reader. */
    private fun readOut(text: String) {
        val accessibility = accessibility?.takeIf { it.isEnabled } ?: return

        @Suppress("DEPRECATION")
        val event = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED)
        event.className = Toast::class.java.name
        event.packageName = app.packageName
        event.text += text
        accessibility.sendAccessibilityEvent(event)
    }

    override fun onActivityStarted(activity: Activity) {
        started++
        turns.becomesVisible()
    }

    override fun onActivityResumed(activity: Activity) {
        if (activity !is BaseActivity) return
        turns.coming()
        // Nothing is built while its window slides in
        val decor = activity.window.decorView
        decor.doOnPreDraw {
            decor.postDelayed(
                { if (activity.lifecycle.currentState == Lifecycle.State.RESUMED) turns.arrived(activity) },
                PageMove.OPEN_MS.toLong(),
            )
        }
        decor.invalidate()
    }

    override fun onActivityPaused(activity: Activity) {
        if (activity is BaseActivity) turns.left()
    }

    override fun onActivityStopped(activity: Activity) {
        if (window?.activity === activity) clear()
        started--
        // Made anew, it comes back
        if (started == 0 && !activity.isChangingConfigurations) turns.gone()
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit

    companion object {
        /** Android's times for a toast. */
        private const val SHORT_MS = 2_000
        private const val LONG_MS = 3_500

        /** From the app's start. */
        fun start(app: Application) {
            val messages = Messages(app)
            app.registerActivityLifecycleCallbacks(messages)
            Message.host = messages
        }
    }
}
