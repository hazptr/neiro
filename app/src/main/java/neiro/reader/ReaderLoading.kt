package neiro.reader

import android.content.Context
import android.graphics.Canvas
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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.view.isVisible
import ca.mpreg.webgpuviewer.viewer.ImagePage
import eu.kanade.tachiyomi.ui.reader.viewer.ReaderThemedContent
import eu.kanade.tachiyomi.util.system.animatorDurationScale
import eu.kanade.tachiyomi.util.system.createReaderThemeContext
import eu.kanade.tachiyomi.util.system.dpToPx
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import neiro.look.LoadingFill
import neiro.look.LoadingSign
import neiro.look.loadingOn
import androidx.compose.ui.graphics.Canvas as ComposeCanvas

/**
 * The chapter is opening: the look's sign in the middle, where the first page goes on with it. It stays until the page
 * has drawn its own, some frames after [isLoading] ends, or has come without one.
 */
@Composable
fun ChapterLoading(isLoading: Boolean, hasFailed: Boolean) {
    var isShown by remember { mutableStateOf(false) }
    LaunchedEffect(isLoading, hasFailed) {
        if (isLoading) pageSignDrawn = CompletableDeferred()
        if (!isLoading && !hasFailed && isShown) {
            withTimeoutOrNull(HAND_OVER_MS) { pageSignDrawn?.await() }
            pageSignDrawn = null
        }
        isShown = isLoading && !hasFailed
    }
    if (hasFailed || (!isLoading && !isShown)) return
    val context = LocalContext.current
    ReaderThemedContent(remember(context) { context.createReaderThemeContext() }) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingSign() }
    }
}

private const val HAND_OVER_MS = 250L

/** Waited for by [ChapterLoading]. */
@Volatile
private var pageSignDrawn: CompletableDeferred<Unit>? = null

/** The sign with a word next to or under it. */
@Composable
fun SmallLoading() = LoadingSign(Modifier.widthIn(max = 72.dp))

/** The page is there in place of its sign, which may never have been drawn. */
fun pageSignGone() {
    pageSignDrawn?.complete(Unit)
}

/** The sign on a page of the high quality reader; it moves only on screen. */
@Composable
fun PageLoading(page: ImagePage.Compose, progress: () -> Float, modifier: Modifier = Modifier) = LoadingSign(
    modifier = modifier.drawBehind { if (!page.presenting) pageSignDrawn?.complete(Unit) },
    progress = progress,
    // Every frame also while the page moves, when each is drawn and uploaded again: with fewer the phone clocks down and
    // more of the scroll's frames come late. The window draws a page that isn't [presenting][ImagePage.Compose.presenting].
    isSeen = { !page.presenting || page.isOnScreen },
)

/**
 * The sign on a page of the standard reader. A plain view: Mihon's is a composition per page, whose animation keeps
 * running after the page has loaded. This one only runs on screen.
 */
class PageLoadingView(context: Context) : View(context) {

    private val look by lazy { loadingOn(context) }
    private val fill = LoadingFill()
    private val scope = CanvasDrawScope()
    private val density = Density(context)
    private val onScreen = Rect()

    /** Pages are laid out before they scroll in, and nothing draws them again when they do. */
    private val whenSeen = object : Runnable {
        override fun run() {
            removeCallbacks(this)
            if (getGlobalVisibleRect(onScreen)) postInvalidateOnAnimation() else postDelayed(this, OFF_SCREEN_MILLIS)
        }
    }

    private val still = context.animatorDurationScale == 0f

    private var progress = 0

    init {
        layoutParams = FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    fun show() {
        progress = 0
        isVisible = true
    }

    fun hide() {
        isVisible = false
    }

    /** The holders go back to 0 once a page is there, to be decoded: it stays as full as it is until [show]. */
    fun setProgress(@IntRange(from = 0, to = 100) progress: Int) {
        if (progress <= 0 || this.progress == progress) return
        this.progress = progress
        invalidate()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        removeCallbacks(whenSeen)
        progress = 0
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) return invalidate()
        removeCallbacks(whenSeen)
        pageSignGone()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val (mark) = look
        setMeasuredDimension(
            mark.width?.value?.toInt()?.dpToPx ?: MeasureSpec.getSize(widthMeasureSpec),
            mark.height.value.toInt().dpToPx,
        )
    }

    override fun onDraw(canvas: Canvas) {
        pageSignDrawn?.complete(Unit)
        val (mark, colors) = look
        val time = if (still) null else SystemClock.uptimeMillis()
        fill.step(progress / 100f, time)
        val direction = if (layoutDirection == LAYOUT_DIRECTION_RTL) LayoutDirection.Rtl else LayoutDirection.Ltr
        scope.draw(density, direction, ComposeCanvas(canvas), Size(width.toFloat(), height.toFloat())) {
            with(mark) { draw(time, fill, colors) }
        }
        if (!still) whenSeen.run()
    }

    override fun getAccessibilityClassName(): CharSequence = ProgressBar::class.java.name

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        if (progress > 0) info.rangeInfo = RangeInfo.obtain(RangeInfo.RANGE_TYPE_INT, 0f, 100f, progress.toFloat())
    }
}

private const val OFF_SCREEN_MILLIS = 100L
