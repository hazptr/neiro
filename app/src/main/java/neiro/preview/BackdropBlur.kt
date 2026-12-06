package neiro.preview

import android.graphics.Bitmap
import androidx.core.graphics.createBitmap
import coil3.size.Size
import coil3.transform.Transformation

/**
 * Blurs the series header's backdrop once, on a small decode (three box blur passes, close to a Gaussian), so the
 * screen draws a plain bitmap while it scrolls instead of running a blur effect on every frame.
 */
internal class BackdropBlur(private val radius: Int) : Transformation() {
    override val cacheKey: String = "neiro-backdrop-blur-$radius"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        val width = input.width
        val height = input.height
        val pixels = IntArray(width * height)
        input.copy(Bitmap.Config.ARGB_8888, false).getPixels(pixels, 0, width, 0, 0, width, height)
        val scratch = IntArray(pixels.size)
        repeat(PASSES) {
            boxBlur(pixels, scratch, width, height, horizontal = true)
            boxBlur(scratch, pixels, width, height, horizontal = false)
        }
        return createBitmap(width, height).apply { setPixels(pixels, 0, width, 0, 0, width, height) }
    }

    /** One running-sum box blur of [src] into [dst] along rows or columns, edges clamped. */
    private fun boxBlur(src: IntArray, dst: IntArray, width: Int, height: Int, horizontal: Boolean) {
        val lines = if (horizontal) height else width
        val length = if (horizontal) width else height
        val window = radius * 2 + 1
        for (line in 0 until lines) {
            fun at(i: Int): Int {
                val p = i.coerceIn(0, length - 1)
                return src[if (horizontal) line * width + p else p * width + line]
            }
            var a = 0
            var r = 0
            var g = 0
            var b = 0
            for (i in -radius..radius) {
                val c = at(i)
                a += c ushr 24
                r += c shr 16 and 0xFF
                g += c shr 8 and 0xFF
                b += c and 0xFF
            }
            for (i in 0 until length) {
                dst[if (horizontal) line * width + i else i * width + line] =
                    (a / window shl 24) or (r / window shl 16) or (g / window shl 8) or (b / window)
                val out = at(i - radius)
                val inc = at(i + radius + 1)
                a += (inc ushr 24) - (out ushr 24)
                r += (inc shr 16 and 0xFF) - (out shr 16 and 0xFF)
                g += (inc shr 8 and 0xFF) - (out shr 8 and 0xFF)
                b += (inc and 0xFF) - (out and 0xFF)
            }
        }
    }

    private companion object {
        const val PASSES = 3
    }
}
