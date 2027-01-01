package neiro.device

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.core.graphics.blue
import androidx.core.graphics.createBitmap
import androidx.core.graphics.green
import androidx.core.graphics.red
import kotlin.math.abs
import kotlin.math.roundToInt

/** The [row] of a [page] that is on the screen, and its [scale]: 1 if the page is as wide as the screen. */
internal data class Seen(val scale: Float, val page: Int, val row: Int) {
    /** From the top of the chapter, in the pages' pixels. */
    val down get() = page * Ruler.HEIGHT + row
}

/**
 * The site's pages are rulers: black and bright stripes of one width, which is their scale on a picture of the screen. The
 * bright ones tell the place wherever one looks, red the page and green the height.
 */
internal object Ruler {
    const val WIDTH = 1080
    const val HEIGHT = 1600
    private const val STRIPE = 40
    private const val RED = 8

    fun page(number: Int): Bitmap {
        val page = createBitmap(WIDTH, HEIGHT)
        val bright = Paint()
        bright.shader = LinearGradient(
            0f,
            0f,
            0f,
            HEIGHT.toFloat(),
            Color.rgb(number * RED, 0, 255),
            Color.rgb(number * RED, 255, 255),
            Shader.TileMode.CLAMP,
        )
        val canvas = Canvas(page)
        canvas.drawColor(Color.BLACK)
        for (left in STRIPE until WIDTH step 2 * STRIPE) {
            canvas.drawRect(left.toFloat(), 0f, left + STRIPE.toFloat(), HEIGHT.toFloat(), bright)
        }
        return page
    }

    /** What is nearest to the middle of the [screen]. Null without a page there. */
    fun read(screen: Bitmap): Seen? = (0 until screen.height step 10).sortedBy {
        abs(it - screen.height / 2)
    }.firstNotNullOfOrNull { read(screen, it) }

    private fun read(screen: Bitmap, y: Int): Seen? {
        val row = IntArray(screen.width).also { screen.getPixels(it, 0, it.size, 0, y, it.size, 1) }
        val edges = (1 until row.size).filter { (row[it].blue > 127) != (row[it - 1].blue > 127) }
        val widths = edges.zipWithNext { from, to -> to - from }
        // Else something lies over the page, or it is no page. Small letters are narrower than a page's stripes at 0.1x
        if (widths.size < 4 || widths.average() < 2.5 ||
            widths.max() - widths.min() > 2 + widths.min() / 10
        ) {
            return null
        }
        // Nearest to the middle, as the first page has the tap zones over its sides. White is a letter's
        val color = row.withIndex().filter { (_, it) -> it.blue > 250 && it.red < 250 }
            .minByOrNull { (x) -> abs(x - row.size / 2) }?.value ?: return null
        return Seen(
            scale = widths.average().toFloat() / STRIPE * WIDTH / screen.width,
            page = (color.red / RED.toFloat()).roundToInt(),
            row = color.green * HEIGHT / 255,
        )
    }
}
