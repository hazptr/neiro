package neiro.home

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Picture
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import androidx.core.graphics.scale
import androidx.core.view.children
import androidx.core.view.descendants
import ca.mpreg.webgpuviewer.viewer.ImageViewerContinuousState
import com.davemorrissey.labs.subscaleview.SubsamplingScaleImageView
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.viewer.Viewer
import eu.kanade.tachiyomi.ui.reader.viewer.pager.PagerPageHolder
import eu.kanade.tachiyomi.ui.reader.viewer.pager.PagerViewer
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.WebGpuViewer
import eu.kanade.tachiyomi.ui.reader.viewer.webtoon.WebtoonAdapter
import eu.kanade.tachiyomi.ui.reader.viewer.webtoon.WebtoonStripImageView
import eu.kanade.tachiyomi.ui.reader.viewer.webtoon.WebtoonViewer
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * What a viewer showed of a chapter, taken on the main thread as drawing commands, which takes a few milliseconds;
 * [render] makes the picture of them on another. Only the page is drawn: no menus, no system bars. Of a long strip
 * there is only the place.
 */
internal class PageShot(
    /** The page shown, the topmost of a strip, by index. */
    val page: Int,
    /** How much of the chapter was read down to the bottom of the screen, 0 to 1. */
    val share: Double,
    /** In a long strip, the topmost page and how much of it was above the screen. */
    val top: SavedPage.StripTop?,
    private val draw: Source?,
) {
    val isStrip: Boolean get() = draw == null

    sealed class Source(val width: Int, val height: Int) {
        class Commands(val picture: Picture) : Source(picture.width, picture.height)
        class Pixels(width: Int, height: Int, val bitmap: () -> Bitmap?) : Source(width, height)
    }

    /** The picture to show and the part of it that is page. */
    class Rendered(val bitmap: Bitmap, val crop: PageCrop) {

        /** What to write to a file. */
        fun pixels(): Bitmap = readable(bitmap)
    }

    /** The picture with the part of it that is page. Null when there's nothing on it. */
    fun render(): Rendered? {
        val draw = draw ?: return null
        val width = draw.width
        val height = draw.height
        val drawn: Bitmap
        // The margins are looked for on a small copy: reading back a whole picture takes the longest
        val small: Bitmap
        val smallWidth = width / SMALLER
        val smallHeight = height / SMALLER
        when (draw) {
            is Source.Commands -> {
                // The pages are bitmaps in graphics memory, which only the renderer can draw
                small = Bitmap.createBitmap(draw.picture, smallWidth, smallHeight, Bitmap.Config.HARDWARE)
                drawn = Bitmap.createBitmap(draw.picture, width, height, Bitmap.Config.HARDWARE)
            }
            is Source.Pixels -> {
                drawn = draw.bitmap() ?: return null
                small = drawn.scale(smallWidth, smallHeight)
            }
        }
        val pixels = readable(small)
        val crop = contentOf(smallWidth, smallHeight) { x, y -> pixels[x, y] } ?: return null
        return Rendered(drawn, crop)
    }

    companion object {
        /** Pictures are at most this wide: sharp on a phone, and small. */
        private const val MAX_WIDTH = 1080
        private const val MAX_HEIGHT = 2400

        /** Less of the screen than this isn't worth a picture. */
        private const val MIN_CONTENT = 0.25

        /** How much smaller the picture is on which margins are looked for. */
        private const val SMALLER = 4

        /** Pixels between the ones looked at, and how far apart their colours may be in a margin. */
        private const val STEP = 2
        private const val TOLERANCE = 12

        private fun readable(bitmap: Bitmap): Bitmap =
            if (bitmap.config == Bitmap.Config.ARGB_8888) bitmap else bitmap.copy(Bitmap.Config.ARGB_8888, false)

        private fun scaleOf(width: Int, height: Int) =
            min(1f, min(MAX_WIDTH / width.toFloat(), MAX_HEIGHT / height.toFloat()))

        /** What [viewer] shows of [chapter]; null when it shows none of its pages yet. */
        fun take(viewer: Viewer, chapter: ReaderChapter, background: Int): PageShot? = when (viewer) {
            is WebtoonViewer -> strip(viewer, chapter)
            is PagerViewer -> pager(viewer, chapter, background)
            is WebGpuViewer -> surface(viewer, chapter)
            else -> null
        }

        private fun pager(viewer: PagerViewer, chapter: ReaderChapter, background: Int): PageShot? {
            val pager = viewer.pager
            val pages = chapter.pages ?: return null
            if (pager.width == 0 || pager.height == 0) return null
            // The page on screen, or the one next to it when that's the note between chapters
            val holder = pager.children.filterIsInstance<PagerPageHolder>()
                .filter { it.page.chapter == chapter && hasImage(it) }
                .minByOrNull { abs(it.left - pager.scrollX) + abs(it.top - pager.scrollY) }
                ?: return null
            if (abs(holder.left - pager.scrollX) > pager.width * 3 / 2) return null
            if (abs(holder.top - pager.scrollY) > pager.height * 3 / 2) return null
            val picture = record(pager.width, pager.height, background) { canvas -> holder.draw(canvas) }
            val page = holder.page
            val share = (page.number.toDouble() / pages.size).coerceIn(0.0, 1.0)
            return PageShot(page.index, share, top = null, Source.Commands(picture))
        }

        private fun strip(viewer: WebtoonViewer, chapter: ReaderChapter): PageShot? {
            val recycler = viewer.recycler
            val pages = chapter.pages ?: return null
            val items = (recycler.adapter as? WebtoonAdapter)?.items ?: return null
            val height = recycler.height
            if (recycler.width == 0 || height == 0) return null

            fun page(view: View) = items.getOrNull(recycler.getChildAdapterPosition(view)) as? ReaderPage
            val shown = recycler.children
                .filter { page(it)?.chapter == chapter && hasImage(it) }
                .sortedBy { it.top }
                .toList()
            val last = shown.lastOrNull() ?: return null
            // The note after the last page takes up much of the screen: the end of that page instead
            val isEnd = page(last)?.index == pages.lastIndex && last.bottom < height
            val shift = if (isEnd) height - last.bottom else 0
            val visible = shown.filter { it.bottom + shift > 0 && it.top + shift < height }
            val first = visible.firstOrNull() ?: return null
            val bottom = visible.last()
            val below = page(bottom)!!
            val read = (min(height - shift, bottom.bottom) - bottom.top).toDouble() / bottom.height
            val top = page(first)!!.index
            return PageShot(
                page = top,
                share = ((below.index + read) / pages.size).coerceIn(0.0, 1.0),
                top = SavedPage.StripTop(top, ((-first.top).toDouble() / first.height).coerceIn(0.0, 1.0))
                    .takeIf { shift == 0 },
                draw = null,
            )
        }

        /**
         * The high quality renderer draws on a surface of its own, which only the system can copy: a [SurfaceView] from
         * Android 14, a [TextureView] before.
         */
        private fun surface(viewer: WebGpuViewer, chapter: ReaderChapter): PageShot? {
            val current = viewer.currentPage as? WebGpuViewer.ViewerReaderPage ?: return null
            val pages = chapter.pages ?: return null
            if (current.page.chapter != chapter || !current.isDecoded) return null
            (viewer.viewerState as? ImageViewerContinuousState)?.let { strip ->
                val share = readTo(strip, current.page) / pages.size
                return PageShot(current.page.index, share, topOf(strip, current.page), draw = null)
            }
            val decor = viewer.activity.window.decorView as ViewGroup
            val view = decor.descendants.firstOrNull {
                val hasPicture = when (it) {
                    is SurfaceView -> it.holder.surface.isValid
                    is TextureView -> it.isAvailable
                    else -> false
                }
                hasPicture && it.isShown && it.width > 0
            } ?: return null
            val scale = scaleOf(view.width, view.height)
            val width = (view.width * scale).roundToInt()
            val height = (view.height * scale).roundToInt()
            val bitmap = createBitmap(width, height)
            val done = CompletableFuture<Boolean>()
            if (view is SurfaceView) {
                val handler = Handler(Looper.getMainLooper())
                PixelCopy.request(view, bitmap, { done.complete(it == PixelCopy.SUCCESS) }, handler)
            } else {
                done.complete((view as TextureView).getBitmap(bitmap) != null)
            }
            return PageShot(
                page = current.page.index,
                share = current.page.number.toDouble() / pages.size,
                top = null,
                draw = Source.Pixels(width, height) {
                    val copied = runCatching { done.get(2, TimeUnit.SECONDS) }.getOrDefault(false)
                    bitmap.takeIf { copied }
                },
            )
        }

        /** The place of [strip] in [page], its topmost page. */
        private fun topOf(strip: ImageViewerContinuousState, page: ReaderPage): SavedPage.StripTop? {
            val height = strip.getPage(0)?.let(strip::getPageSlotHeight)?.takeIf { it > 0 } ?: return null
            return SavedPage.StripTop(page.index, (strip.scrollY / height).toDouble().coerceIn(0.0, 1.0))
        }

        /** The pages of [strip] read down to the bottom of the screen, from [top], its topmost page, on. */
        private fun readTo(strip: ImageViewerContinuousState, top: ReaderPage): Double {
            var left = strip.scrollY + strip.height / strip.scale
            for (index in 0..(top.chapter.pages.orEmpty().lastIndex - top.index)) {
                val height = strip.getPage(index)?.let(strip::getPageSlotHeight)?.takeIf { it > 0 }
                    ?: return (top.index + index).toDouble().coerceAtLeast(1.0)
                if (left <= height) return top.index + index + (left / height).toDouble()
                left -= height
            }
            return top.chapter.pages.orEmpty().size.toDouble()
        }

        /** Where the strip of [viewer] is in [chapter]; null for a pager, and between chapters. */
        fun topOf(viewer: Viewer, chapter: ReaderChapter): SavedPage.StripTop? = when (viewer) {
            is WebtoonViewer -> {
                val recycler = viewer.recycler
                val items = (recycler.adapter as? WebtoonAdapter)?.items.orEmpty()
                recycler.children.filter { it.bottom > 0 }.minByOrNull { it.top }?.let { view ->
                    val page = items.getOrNull(recycler.getChildAdapterPosition(view)) as? ReaderPage
                    page?.takeIf { it.chapter == chapter && hasImage(view) }?.let {
                        SavedPage.StripTop(it.index, ((-view.top).toDouble() / view.height).coerceIn(0.0, 1.0))
                    }
                }
            }
            is WebGpuViewer -> {
                val page = (viewer.currentPage as? WebGpuViewer.ViewerReaderPage)?.takeIf { it.isDecoded }?.page
                (viewer.viewerState as? ImageViewerContinuousState)
                    ?.let { strip -> page?.takeIf { it.chapter == chapter }?.let { topOf(strip, it) } }
            }
            else -> null
        }

        private inline fun record(width: Int, height: Int, background: Int, draw: (Canvas) -> Unit): Picture {
            val scale = scaleOf(width, height)
            val picture = Picture()
            val canvas = picture.beginRecording((width * scale).roundToInt(), (height * scale).roundToInt())
            try {
                canvas.drawColor(background)
                canvas.scale(scale, scale)
                draw(canvas)
            } finally {
                picture.endRecording()
            }
            return picture
        }

        /** Whether [holder], a page's view, shows its image and not a placeholder. */
        fun hasImage(holder: View): Boolean = (holder as? ViewGroup)?.children.orEmpty().any { view ->
            view.visibility == View.VISIBLE && view.height > 0 && when (view) {
                is WebtoonStripImageView -> true
                is SubsamplingScaleImageView -> view.isReady
                is ImageView -> view.drawable != null
                else -> false
            }
        }

        /**
         * A [width] by [height] picture without the margins of one colour around what's on it; null when too little is
         * left to recognise. The first row and column of what's on it go too: in a picture made smaller they hold some of
         * the margin.
         */
        fun contentOf(width: Int, height: Int, pixel: (Int, Int) -> Int): PageCrop? {
            var left = 0
            var top = 0
            var right = width
            var bottom = height
            if (right - left < STEP || bottom - top < STEP) return null

            fun isPlainRow(y: Int): Boolean {
                val colour = pixel(left, y)
                return (left until right step STEP).all { isClose(pixel(it, y), colour) }
            }

            fun isPlainColumn(x: Int): Boolean {
                val colour = pixel(x, top)
                return (top until bottom step STEP).all { isClose(pixel(x, it), colour) }
            }
            // Margins keep one colour: a plain part of the page in another colour ends them
            val above = pixel(left, top)
            while (top < bottom && isPlainRow(top) && isClose(pixel(left, top), above)) top++
            if (bottom - top < height * MIN_CONTENT) return null
            val below = pixel(left, bottom - 1)
            while (bottom > top && isPlainRow(bottom - 1) && isClose(pixel(left, bottom - 1), below)) bottom--
            if (bottom - top < height * MIN_CONTENT) return null
            val before = pixel(left, top)
            while (left < right && isPlainColumn(left) && isClose(pixel(left, top), before)) left++
            val after = pixel(right - 1, top)
            while (right > left && isPlainColumn(right - 1) && isClose(pixel(right - 1, top), after)) right--
            if (right - left < width * MIN_CONTENT) return null
            if (top > 0) top++
            if (bottom < height) bottom--
            if (left > 0) left++
            if (right < width) right--
            return PageCrop(
                left.toDouble() / width,
                top.toDouble() / height,
                right.toDouble() / width,
                bottom.toDouble() / height,
            )
        }

        private fun isClose(a: Int, b: Int): Boolean =
            abs((a shr 16 and 0xFF) - (b shr 16 and 0xFF)) <= TOLERANCE &&
                abs((a shr 8 and 0xFF) - (b shr 8 and 0xFF)) <= TOLERANCE &&
                abs((a and 0xFF) - (b and 0xFF)) <= TOLERANCE
    }
}
