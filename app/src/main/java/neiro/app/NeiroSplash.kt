package neiro.app

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.window.SplashScreenView
import androidx.annotation.RequiresApi
import androidx.core.splashscreen.SplashScreen
import eu.kanade.tachiyomi.R

/** Plays the brush icon to its end, then lets it swell and fade into the app. */
object NeiroSplash {

    private const val EXIT_DURATION = 450L

    /** Longest the app waits for the icon animation after it is ready; past this it leaves at once. */
    private const val MAX_WAIT = 1500L

    /**
     * The reported start of the icon animation can be earlier than its first frame on a busy launch; without this
     * margin the still copy could replace the last strokes before they are drawn.
     */
    private const val START_MARGIN = 250L

    /**
     * Sets the exit animation on Android 12+, where the splash plays the brush. Older versions keep Mihon's exit:
     * their icon is static, and the compat library adds a splash view for every listener set, so a second listener
     * would leave one on screen. On 12+ the platform listener is used directly: the compat one re-applies the
     * theme's bar colours over the ones the app has set by then.
     */
    fun setExitAnimation(activity: Activity, splashScreen: SplashScreen?) {
        if (splashScreen != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setPlatformExit(activity)
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun setPlatformExit(activity: Activity) {
        val content = activity.findViewById<View>(android.R.id.content)
        activity.splashScreen.setOnExitAnimationListener { view ->
            if (!ValueAnimator.areAnimatorsEnabled()) {
                view.remove()
                return@setOnExitAnimationListener
            }
            val start = view.iconAnimationStart?.toEpochMilli() ?: 0L
            val duration = view.iconAnimationDuration?.toMillis() ?: 0L
            val wait = if (start > 0) {
                (start + duration + START_MARGIN - System.currentTimeMillis()).coerceIn(0, MAX_WAIT)
            } else {
                0L
            }
            view.postDelayed({ exit(view, content) }, wait)
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun exit(splash: SplashScreenView, content: View) {
        val icon = movableIcon(splash)
        val standard = PathInterpolator(0.4F, 0F, 0.2F, 1F)
        val accelerate = PathInterpolator(0.4F, 0F, 1F, 1F)
        val decelerate = PathInterpolator(0.2F, 0F, 0F, 1F)
        AnimatorSet().apply {
            // the icon grows first and fades behind its growth; the splash colour goes last (it holds the icon)
            val animators = mutableListOf<Animator>(
                ObjectAnimator.ofFloat(splash, View.ALPHA, 1F, 0F).apply {
                    startDelay = EXIT_DURATION * 2 / 5
                    duration = EXIT_DURATION * 3 / 5
                    interpolator = standard
                },
                ObjectAnimator.ofFloat(content, View.SCALE_X, 1.06F, 1F).setDuration(EXIT_DURATION).apply {
                    interpolator = decelerate
                },
                ObjectAnimator.ofFloat(content, View.SCALE_Y, 1.06F, 1F).setDuration(EXIT_DURATION).apply {
                    interpolator = decelerate
                },
            )
            if (icon != null) {
                animators += listOf(
                    ObjectAnimator.ofFloat(icon, View.SCALE_X, 1F, 1.4F).setDuration(EXIT_DURATION).apply {
                        interpolator = standard
                    },
                    ObjectAnimator.ofFloat(icon, View.SCALE_Y, 1F, 1.4F).setDuration(EXIT_DURATION).apply {
                        interpolator = standard
                    },
                    ObjectAnimator.ofFloat(icon, View.ALPHA, 1F, 0F).apply {
                        startDelay = EXIT_DURATION / 5
                        duration = EXIT_DURATION * 3 / 5
                        interpolator = accelerate
                    },
                )
            }
            playTogether(animators)
            addListener(
                object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        content.scaleX = 1F
                        content.scaleY = 1F
                        splash.remove()
                    }
                },
            )
            start()
        }
    }

    /**
     * The animated icon is drawn on a surface that ignores view scale and alpha, so the exit moves a still copy of
     * its last frame laid over it. Null when the splash has no icon.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    private fun movableIcon(splash: SplashScreenView): View? {
        val icon = splash.iconView ?: return null
        // the system draws the splash in the system's dark mode, which the app's own theme setting can differ from
        val system = Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        val config = Configuration(splash.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or system
        }
        val drawable = splash.context.createConfigurationContext(config).getDrawable(R.drawable.neiro_splash_still)
        // at its own size, centred: the system shows the 288dp icon through a smaller window
        val still = ImageView(splash.context).apply {
            setImageDrawable(drawable)
            scaleType = ImageView.ScaleType.CENTER
        }
        // LEFT, not START: the margins are the icon's left/top, in right-to-left layouts too
        val params = FrameLayout.LayoutParams(icon.width, icon.height, Gravity.TOP or Gravity.LEFT).apply {
            leftMargin = icon.left
            topMargin = icon.top
        }
        splash.addView(still, params)
        icon.visibility = View.INVISIBLE
        return still
    }
}
