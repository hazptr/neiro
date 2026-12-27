package neiro.home

import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.ceil

/**
 * How high the parts of Home's Reading are on a phone, in pixels, so that all of them show without scrolling: the
 * [picture], and the covers of Try next, which are [cover] wide. [hasStrip]: there is room for the covers being read.
 */
internal data class HomeFit(val picture: Int, val cover: Int, val hasStrip: Boolean) {

    companion object {
        /**
         * On a page [width] wide, its clock [top] high, with [room] left by what never gives way. The covers being read
         * take [strip], Try next takes [next] besides its covers, null without it.
         *
         * First the picture gives way, down to half its width, then Try next's covers, then the picture once more, then
         * the covers being read go, and at last the picture gets lower still. After that the page scrolls.
         */
        fun Density.homeFit(width: Int, top: Int, room: Int, strip: Int, next: Int?): HomeFit {
            val least = (width * 0.44f).toInt()
            fun fit(strip: Int, picture: Int, smallest: Dp): HomeFit {
                val left = room - strip - (next ?: 8.dp.roundToPx())
                val cover = if (next == null) {
                    0
                } else {
                    ((left - picture) * RowSizes.COVER).toInt()
                        .coerceIn(smallest.roundToPx(), TRY_NEXT_COVER.roundToPx())
                }
                val rest = left - ceil(cover / RowSizes.COVER).toInt()
                return HomeFit(rest.coerceAtMost(top + (width * 1.4f).toInt()), cover, hasStrip = strip > 0)
            }
            return fit(strip, width / 2, 80.dp).takeIf { it.picture >= least }
                ?: fit(0, least, 64.dp).let { it.copy(picture = it.picture.coerceAtLeast((width * 0.37f).toInt())) }
        }
    }
}
