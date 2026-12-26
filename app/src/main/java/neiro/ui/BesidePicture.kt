package neiro.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import ca.mpreg.webgpuviewer.viewer.ImagePage
import ca.mpreg.webgpuviewer.viewer.ImageViewerState
import kotlin.math.abs

/** Whether a [tap] in the high quality viewer, in shares of its size, is beside the picture [page] shows. */
fun ImageViewerState.isBeside(tap: Offset, page: ImagePage): Boolean = isBeside(
    tap = tap,
    window = Size(width.toFloat(), height.toFloat()),
    picture = Size(page.width.toFloat(), page.height.toFloat()),
    at = Offset(page.x, page.y),
    scale = page.scale,
)

/** The [picture]'s middle is [at] from the [window]'s, in shares of the window before it is [scale]d. */
internal fun isBeside(tap: Offset, window: Size, picture: Size, at: Offset, scale: Float): Boolean {
    val x = (tap.x - 0.5f - at.x * scale) * window.width
    val y = (tap.y - 0.5f - at.y * scale) * window.height
    return abs(x) > picture.width * scale / 2 || abs(y) > picture.height * scale / 2
}
