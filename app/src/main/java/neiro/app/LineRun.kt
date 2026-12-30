package neiro.app

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
import android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import androidx.annotation.ColorRes
import androidx.annotation.RequiresApi
import androidx.core.animation.doOnEnd
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.withTranslation
import androidx.core.splashscreen.SplashScreen
import eu.kanade.tachiyomi.R
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat

// In the launch drawing's units
private const val CANVAS = 108F
private const val SEEN = 72F // what Android shows of it, in a circle
private const val WIDTH = 3.8425F
private const val START_X = 28.708F
private const val START_Y = -14.969F
private const val BEND_X = 46.708F
private const val LEVEL_X = 64.708F
private const val LEVEL_Y = -17.498F

private const val TOTAL_MS = 340F
private const val BARS_MS = 240L // the ground is half gone
private const val FRAME_MS = 100L // the longest wait for the first frame
private val RUN = PathInterpolator(0.2F, 0F, 0.2F, 1F)
private val FADE = PathInterpolator(0.4F, 0F, 0.6F, 1F)

/**
 * Line's launch from where the still logo stands: the N stays, its line runs on to both edges of the screen, and the
 * page comes. Only the app can draw out there: the system cuts its icon to a circle.
 *
 * [icon] is the logo on screen, [across] units wide, and [colors] what it was drawn from. [removeSplash] takes it away.
 */
@SuppressLint("ViewConstructor")
internal class LineRun private constructor(
    activity: Activity,
    colors: Context,
    icon: View,
    across: Float,
    @ColorRes ink: Int,
    private val removeSplash: () -> Unit,
) : View(activity) {

    private val unit = icon.width / across
    private val middleX: Float
    private val middleY: Float
    private val ground = colors.getColor(IconMark.Line.splashBackground)
    private val mark = context.getDrawable(R.drawable.neiro_splash_still)!!.mutate()
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = WIDTH * unit
        strokeCap = Paint.Cap.ROUND
        color = colors.getColor(ink)
    }
    private val way = PathMeasure()
    private val drawn = Path()
    private var giveBarsBack = Runnable {}
    private val clock = ValueAnimator.ofFloat(0F, TOTAL_MS).setDuration(TOTAL_MS.toLong()).apply {
        interpolator = LinearInterpolator()
        addUpdateListener { invalidate() }
        doOnEnd {
            giveBarsBack.run()
            (parent as? ViewGroup)?.removeView(this@LineRun)
        }
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        val place = IntArray(2).also(icon::getLocationInWindow)
        middleX = place[0] + icon.width / 2F
        middleY = place[1] + icon.height / 2F
        val half = (CANVAS / 2 * unit).toInt()
        mark.setTint(pen.color)
        mark.setBounds(-half, -half, half, half)
    }

    private fun start() {
        if (parent == null || clock.isStarted) return
        removeSplash()
        clock.start()
        postDelayed({ giveBarsBack.run() }, BARS_MS)
    }

    /** The page's bar icons can be as dark or light as the [ground], when the app's mode isn't the system's. */
    @RequiresApi(Build.VERSION_CODES.S)
    private fun matchBars() {
        val bars = (context as Activity).window.insetsController ?: return
        val icons = APPEARANCE_LIGHT_STATUS_BARS or APPEARANCE_LIGHT_NAVIGATION_BARS
        val ofPage = bars.systemBarsAppearance and icons
        val ofGround = if (ColorUtils.calculateLuminance(ground) > 0.5) icons else 0
        if (ofPage == ofGround) return
        bars.setSystemBarsAppearance(ofGround, icons)
        giveBarsBack = Runnable {
            giveBarsBack = Runnable {}
            // Unless the page has set its own since
            if (bars.systemBarsAppearance and icons == ofGround) bars.setSystemBarsAppearance(ofPage, icons)
        }
    }

    private fun stop() {
        removeSplash()
        post(clock::end)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        // Turned half way: nothing here would be in its place
        if (oldw != 0) stop()
    }

    override fun onDraw(canvas: Canvas) {
        try {
            draw(canvas, clock.animatedValue as Float)
        } catch (e: RuntimeException) {
            // Only decoration: the page is there without it
            logcat(LogPriority.ERROR, e)
            stop()
        }
    }

    private fun draw(canvas: Canvas, ms: Float) {
        canvas.drawColor(ColorUtils.setAlphaComponent(ground, left(ms, 160F, 160F)))
        val share = RUN.getInterpolation((ms / 220F).coerceAtMost(1F))
        canvas.withTranslation(middleX, middleY) {
            // One layer, or the line would show through the N as both fade
            saveLayerAlpha(
                -middleX,
                mark.bounds.top.toFloat(),
                width - middleX,
                mark.bounds.bottom.toFloat(),
                left(ms, 200F, 140F),
            )
            mark.draw(this)
            if (share > 0F) {
                run(this, (width - middleX) / unit, share)
                rotate(180F)
                run(this, middleX / unit, share)
            }
            restore()
        }
    }

    /** What is left of something that fades over [long] from [start], 0 to 255. */
    private fun left(ms: Float, start: Float, long: Float) =
        (255 * (1 - FADE.getInterpolation(((ms - start) / long).coerceIn(0F, 1F)))).toInt()

    /** The line to the right, [share] of the way until its round end is past the [edge]. */
    private fun run(canvas: Canvas, edge: Float, share: Float) {
        drawn.rewind()
        drawn.moveTo(START_X * unit, START_Y * unit)
        drawn.cubicTo(BEND_X * unit, LEVEL_Y * unit, BEND_X * unit, LEVEL_Y * unit, LEVEL_X * unit, LEVEL_Y * unit)
        drawn.lineTo(maxOf(edge + WIDTH, LEVEL_X) * unit, LEVEL_Y * unit)
        way.setPath(drawn, false)
        val long = way.length * share
        drawn.rewind()
        way.getSegment(0F, long, drawn, true)
        canvas.drawPath(drawn, pen)
    }

    companion object {
        /** Takes the launch over from the system when the app's first frame is there. */
        @RequiresApi(Build.VERSION_CODES.S)
        fun follow(activity: Activity, duration: Long) {
            activity.splashScreen.setOnExitAnimationListener { splash ->
                val startedAt = splash.iconAnimationStart?.toEpochMilli() ?: 0L
                splash.postDelayed(
                    {
                        val run = make(splash.iconView, splash::remove) { icon ->
                            val ink = LauncherIcon.current.color.ink
                            LineRun(activity, inSystemMode(activity), icon, SEEN, ink, splash::remove)
                        }
                        if (run != null) {
                            (activity.window.decorView as ViewGroup).addView(run)
                            run.matchBars()
                            // Only once this is on the screen may the system's picture go
                            run.viewTreeObserver.registerFrameCommitCallback { run.post(run::start) }
                            run.postDelayed(run::start, FRAME_MS)
                        }
                    },
                    timeLeft(startedAt, duration, System.currentTimeMillis()),
                )
            }
        }

        /** Before Android 12 the logo is a view in the app's own window, drawn from the manifest's theme. */
        fun follow(activity: Activity, splashScreen: SplashScreen) {
            splashScreen.setOnExitAnimationListener { splash ->
                // As in MainActivity: it comes with a wrong one
                splash.iconView.translationY = 0F
                val run = make(splash.iconView, splash::remove) { icon ->
                    LineRun(activity, activity, icon, CANVAS, LauncherIcon.First.color.ink, splash::remove)
                }
                if (run != null) {
                    (activity.window.decorView as ViewGroup).addView(run)
                    run.start()
                }
            }
        }

        /** The run, or null and no splash when there is nothing to run from. */
        private fun make(icon: View?, removeSplash: () -> Unit, run: (View) -> LineRun): LineRun? {
            val made = try {
                icon?.takeIf { it.width > 0 }?.let(run)
            } catch (e: RuntimeException) {
                logcat(LogPriority.ERROR, e)
                null
            }
            if (made == null) removeSplash()
            return made
        }

        /** The system drew its part in its own dark mode, which can differ from the app's. */
        private fun inSystemMode(activity: Activity): Context {
            val system = Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
            val config = Configuration(activity.resources.configuration).apply {
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or system
            }
            return activity.createConfigurationContext(config)
        }

        /** Until the logo is drawn. Never longer than that takes, also when the device's clock was set meanwhile. */
        internal fun timeLeft(startedAt: Long, duration: Long, now: Long) =
            (startedAt + duration - now).coerceIn(0L, duration)
    }
}
