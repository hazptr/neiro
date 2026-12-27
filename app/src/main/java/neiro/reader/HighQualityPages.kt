package neiro.reader

import ca.mpreg.webgpuviewer.filter.Lut3d
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences.ScaleType

/** How the high quality reader shows its pages, as the standard one does. */
internal object HighQualityPages {

    /** Grayscale and inverted colors, `viewerColorFilter` as a table. Two steps are exact, as each is a straight line. */
    fun colors(grayscale: Boolean, inverted: Boolean): Lut3d? {
        if (!grayscale && !inverted) return null
        val data = ArrayList<Float>(24)
        for (blue in 0..1) {
            for (green in 0..1) {
                for (red in 0..1) {
                    val color = listOf(red, green, blue).map { if (inverted) 1f - it else it.toFloat() }
                    data += if (grayscale) {
                        val gray = 0.213f * color[0] + 0.715f * color[1] + 0.072f * color[2]
                        listOf(gray, gray, gray)
                    } else {
                        color
                    }
                }
            }
        }
        return Lut3d(size = 2, data.toFloatArray())
    }

    /** The scale of a [width] by [height] page at rest; null for fit screen, the renderer's own. */
    fun scale(
        type: ScaleType,
        width: Float,
        height: Float,
        screenWidth: Float,
        screenHeight: Float,
    ): Float? = when (type) {
        ScaleType.FIT_SCREEN -> null
        ScaleType.STRETCH -> maxOf(screenWidth / width, screenHeight / height)
        ScaleType.FIT_WIDTH -> screenWidth / width
        ScaleType.FIT_HEIGHT -> screenHeight / height
        ScaleType.ORIGINAL_SIZE -> 1f
        ScaleType.SMART_FIT -> if (height > width) screenWidth / width else screenHeight / height
    }?.coerceAtLeast(0.01f)

    /** The scale of a strip at rest, [minWidth] and the [sidePadding] on each side in percent of the screen's width. */
    fun stripScale(minWidth: Int, sidePadding: Int): Float = minWidth / 100f * (1f - 2 * sidePadding / 100f)
}
