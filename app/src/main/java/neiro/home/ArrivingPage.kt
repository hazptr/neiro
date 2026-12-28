package neiro.home

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.abs

/**
 * The picture [image] over the opening reader, where the page it shows will be, so the reader comes in with it. Touches
 * go through it, and end it.
 */
@SuppressLint("ViewConstructor")
internal class ArrivingPage(context: Context, private val image: Bitmap) : View(context) {

    var touched = false
        private set

    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val place = RectF()

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        // The picture is of the reader's whole screen, so that's where it goes
        place.set(0f, 0f, w.toFloat(), w.toFloat() * image.height / image.width)
        // The screen has another shape now: the page can't be in the same place, so all of the picture shows
        if (abs(place.height() - h) > h * 0.02f) {
            val scale = minOf(w / image.width.toFloat(), h / image.height.toFloat())
            place.set(0f, 0f, image.width * scale, image.height * scale)
            place.offset((w - place.width()) / 2, (h - place.height()) / 2)
        }
    }

    override fun onDraw(canvas: Canvas) = canvas.drawBitmap(image, null, place, paint)

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        touched = true
        return false
    }

    suspend fun fade() = suspendCancellableCoroutine { continuation ->
        val fade = animate().alpha(0f).setDuration(FADE).withEndAction {
            if (continuation.isActive) continuation.resume(Unit)
        }
        continuation.invokeOnCancellation { post { fade.cancel() } }
    }

    companion object {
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
