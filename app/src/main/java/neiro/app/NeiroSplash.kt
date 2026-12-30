package neiro.app

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import androidx.core.splashscreen.SplashScreen

/**
 * On Android 12+ the splash writes the brush icon. The app's first frame waits until the brush has had its full
 * time, and the system then fades the splash out as it does for Mihon. Only Line's has an exit listener, [LineRun]:
 * one makes the system hand the splash to the app, and the animated icon's surface can drop frames on the way. Line's
 * stands still by then.
 */
object NeiroSplash {

    /** Gives back the splash that still needs Mihon's exit: none when Line's runs. */
    fun letBrushFinish(activity: Activity, splashScreen: SplashScreen?): SplashScreen? {
        if (splashScreen == null || !ValueAnimator.areAnimatorsEnabled()) return splashScreen
        val mark = LauncherIcon.current.mark
        // Opened from the launcher, not from a notification, a shortcut or a link
        val runs = mark == IconMark.Line && activity.intent.action == Intent.ACTION_MAIN
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            if (!runs) return splashScreen
            LineRun.follow(activity, splashScreen)
            return null
        }
        val duration = activity.resources.getInteger(mark.splashDuration)
        if (runs) LineRun.follow(activity, duration.toLong())
        holdFirstFrame(activity, duration)
        return splashScreen
    }

    private fun holdFirstFrame(activity: Activity, duration: Int) {
        // the brush started when the launch window appeared, before this activity was created
        val end = SystemClock.uptimeMillis() + duration
        val content = activity.findViewById<View>(android.R.id.content)
        content.viewTreeObserver.addOnPreDrawListener(
            object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    if (SystemClock.uptimeMillis() < end) {
                        // Compose lays out what changed when it draws: this way it is done by the time it may
                        ((content as? ViewGroup)?.getChildAt(0) as? ViewGroup)?.getChildAt(0)?.requestLayout()
                        return false
                    }
                    content.viewTreeObserver.removeOnPreDrawListener(this)
                    return true
                }
            },
        )
    }
}
