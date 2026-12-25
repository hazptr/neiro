package neiro.reader

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.RangeInfo
import android.widget.FrameLayout
import android.widget.ProgressBar
import androidx.annotation.IntRange
import androidx.compose.ui.graphics.toArgb
import androidx.core.view.isVisible
import eu.kanade.presentation.theme.themeColorScheme
import eu.kanade.tachiyomi.util.system.animatorDurationScale
import eu.kanade.tachiyomi.util.system.dpToPx
import kotlin.math.PI
import kotlin.math.cos

/**
 * A page's loading ring. It looks like Material's but is a plain view: Mihon's is a composition per page, whose
 * animation keeps running every frame after the page has loaded and the ring is hidden. This one only runs on screen.
 */
class LoadingRing(context: Context) : View(context) {

    private val colors by lazy { themeColorScheme(context) }

    private val stroke = 4.dpToPx.toFloat()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = stroke
    }
    private val onScreen = Rect()

    private val still = context.animatorDurationScale == 0f

    private var progress = 0

    init {
        layoutParams = FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    fun show() {
        isVisible = true
    }

    fun hide() {
        isVisible = false
    }

    fun setProgress(@IntRange(from = 0, to = 100) progress: Int) {
        if (this.progress == progress) return
        this.progress = progress
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val size = SIZE_DP.dpToPx
        setMeasuredDimension(size, size)
    }

    override fun onDraw(canvas: Canvas) {
        val time = if (still) 0f else SystemClock.uptimeMillis() % TURN_MILLIS / TURN_MILLIS.toFloat()
        val start = time * 360f - 90f
        // Below zero when the size isn't known
        if (progress <= 0) {
            // Grows and shrinks over a turn, back at its size when the next begins
            val sweep = 155f - 125f * cos(time * 2 * PI).toFloat()
            drawArc(canvas, start, sweep, colors.primary.toArgb())
        } else {
            val sweep = progress * 3.6f
            // The caps are round, so the arcs stop a cap short of the gap on both sides
            val gap = Math.toDegrees(2.0 * stroke / ((width - stroke) / 2)).toFloat()
            val track = 360f - sweep - 2 * gap
            if (track > 0) drawArc(canvas, start + sweep + gap, track, colors.secondaryContainer.toArgb())
            drawArc(canvas, start, sweep, colors.primary.toArgb())
        }
        if (still) return
        // The strip lays pages out before they scroll in, and nothing calls onDraw again when they do
        if (getGlobalVisibleRect(onScreen)) postInvalidateOnAnimation() else postInvalidateDelayed(OFF_SCREEN_MILLIS)
    }

    override fun getAccessibilityClassName(): CharSequence = ProgressBar::class.java.name

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        if (progress > 0) info.rangeInfo = RangeInfo.obtain(RangeInfo.RANGE_TYPE_INT, 0f, 100f, progress.toFloat())
    }

    private fun drawArc(canvas: Canvas, start: Float, sweep: Float, color: Int) {
        paint.color = color
        val inset = stroke / 2
        canvas.drawArc(inset, inset, width - inset, height - inset, start, sweep, false, paint)
    }
}

private const val SIZE_DP = 40
private const val TURN_MILLIS = 2000L
private const val OFF_SCREEN_MILLIS = 100L
