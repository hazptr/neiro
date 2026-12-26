package neiro.app

import android.app.Activity
import android.app.Application
import android.os.Build
import android.os.Bundle

/**
 * Keeps activities behind the system bars when they are recreated, as Mihon does for a change of colour theme. Android
 * keeps the window then, and from 15 on its new owner goes back to standing clear of the bars until the activity is
 * started anew: it takes the old default first and ignores every later call, so this one comes before `onCreate`.
 */
internal object EdgeToEdge : Application.ActivityLifecycleCallbacks {
    override fun onActivityPreCreated(activity: Activity, savedInstanceState: Bundle?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            activity.window.setDecorFitsSystemWindows(false)
        }
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
