package neiro.app

import android.animation.ValueAnimator
import android.app.Activity
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.view.ViewTreeObserver
import androidx.core.splashscreen.SplashScreen
import eu.kanade.tachiyomi.R

/**
 * On Android 12+ the splash writes the brush icon. The app's first frame waits until the brush has had its full
 * time, and the system then fades the splash out as it does for Mihon. No exit listener on purpose: one makes the
 * system hand the splash to the app, and the animated icon's surface can drop frames on the way.
 */
object NeiroSplash {

    fun letBrushFinish(activity: Activity, splashScreen: SplashScreen?) {
        if (splashScreen == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        if (!ValueAnimator.areAnimatorsEnabled()) return
        // the brush started when the launch window appeared, before this activity was created
        val end = SystemClock.uptimeMillis() + activity.resources.getInteger(R.integer.neiro_splash_duration)
        val content = activity.findViewById<View>(android.R.id.content)
        content.viewTreeObserver.addOnPreDrawListener(
            object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    if (SystemClock.uptimeMillis() < end) return false
                    content.viewTreeObserver.removeOnPreDrawListener(this)
                    return true
                }
            },
        )
    }
}
