package neiro.home

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import androidx.core.animation.doOnEnd
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.abs

/**
 * The picture [image] over the opening reader: first where Home had it, in [frame], then growing to where the page it
 * shows is. Touches go through it, and end it.
 */
@SuppressLint("ViewConstructor")
internal class ArrivingPage(
    context: Context,
    private val image: Bitmap,
    crop: PageCrop,
    private val frame: Rect,
) : View(context) {

    var touched = false
        private set

    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val grown = CompletableDeferred<Unit>()
    private var progress = 0f

    /** Where the whole picture is while Home's frame shows [crop] of it. */
    private val start = homeRect(image.width, image.height, crop, frame.width().toFloat(), frame.height().toFloat())
        .apply { offset(frame.left.toFloat(), frame.top.toFloat()) }
    private val end = RectF()
    private val target = RectF()

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(canvas: Canvas) {
        if (progress == 0f) {
            target.set(start)
        } else {
            // The picture is of the reader's whole screen, so that's where it goes
            end.set(0f, 0f, width.toFloat(), width.toFloat() * image.height / image.width)
            // The screen has another shape now: the page can't be in the same place, so all of the picture shows
            if (abs(end.height() - height) > height * 0.02f) fit(end)
            target.set(
                lerp(start.left, end.left),
                lerp(start.top, end.top),
                lerp(start.right, end.right),
                lerp(start.bottom, end.bottom),
            )
        }
        val saved = canvas.save()
        canvas.clipRect(
            lerp(frame.left.toFloat(), 0f),
            lerp(frame.top.toFloat(), 0f),
            lerp(frame.right.toFloat(), width.toFloat()),
            lerp(frame.bottom.toFloat(), height.toFloat()),
        )
        canvas.drawBitmap(image, null, target, paint)
        canvas.restoreToCount(saved)
    }

    private fun fit(rect: RectF) {
        val scale = minOf(width / image.width.toFloat(), height / image.height.toFloat())
        val w = image.width * scale
        val h = image.height * scale
        rect.set((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2)
    }

    private fun lerp(from: Float, to: Float) = from + (to - from) * progress

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        touched = true
        return false
    }

    suspend fun grow() {
        animate(GROW) {
            progress = it
            invalidate()
        }
        grown.complete(Unit)
    }

    suspend fun awaitGrown() = grown.await()

    suspend fun fade() = animate(FADE) { alpha = 1f - it }

    private suspend fun animate(millis: Long, step: (Float) -> Unit) = suspendCancellableCoroutine { continuation ->
        val animator = ValueAnimator.ofFloat(0f, 1f)
        animator.duration = millis
        animator.interpolator = FastOutSlowInInterpolator()
        animator.addUpdateListener { step(it.animatedValue as Float) }
        animator.doOnEnd { if (continuation.isActive) continuation.resume(Unit) }
        continuation.invokeOnCancellation { post { animator.cancel() } }
        animator.start()
    }

    companion object {
        private const val GROW = 300L
        private const val FADE = 120L

        /** Where the whole picture goes for its [crop] to fill a [width] by [height] frame, the middle of it showing. */
        fun homeRect(imageWidth: Int, imageHeight: Int, crop: PageCrop, width: Float, height: Float): RectF {
            val contentWidth = ((crop.right - crop.left) * imageWidth).toFloat()
            val contentHeight = ((crop.bottom - crop.top) * imageHeight).toFloat()
            val scale = maxOf(width / contentWidth, height / contentHeight)
            val left = (width - contentWidth * scale) / 2 - (crop.left * imageWidth * scale).toFloat()
            val top = (height - contentHeight * scale) / 2 - (crop.top * imageHeight * scale).toFloat()
            return RectF(left, top, left + imageWidth * scale, top + imageHeight * scale)
        }
    }
}
