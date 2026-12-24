package neiro.home

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import eu.kanade.tachiyomi.data.coil.ImageDecoder
import kotlin.math.max
import kotlin.math.roundToInt

/** A kept page [image], its [crop] filling the space. */
@Composable
internal fun KeptPicture(image: Bitmap, crop: PageCrop, modifier: Modifier) {
    val bitmap = remember(image) { image.asImageBitmap() }
    Spacer(
        modifier.clipToBounds().drawBehind {
            val to = ArrivingPage.homeRect(image.width, image.height, crop, size.width, size.height)
            drawImage(
                image = bitmap,
                dstOffset = IntOffset(to.left.roundToInt(), to.top.roundToInt()),
                dstSize = IntSize(to.width().roundToInt(), to.height().roundToInt()),
                filterQuality = FilterQuality.Medium,
            )
        },
    )
}

/** A page loaded now, filling the space from its top. */
@Composable
internal fun LoadedPicture(image: ImageDecoder.StripsImage, modifier: Modifier) {
    val strips = remember(image) { image.strips.map { it.asImageBitmap() } }
    Spacer(
        modifier.clipToBounds().drawBehind {
            val scale = max(size.width / image.width, size.height / image.height)
            val left = ((size.width - image.width * scale) / 2).roundToInt()
            var rows = 0
            for (strip in strips) {
                val top = (rows * scale).roundToInt()
                if (top >= size.height) break
                rows += strip.height
                drawImage(
                    image = strip,
                    dstOffset = IntOffset(left, top),
                    dstSize = IntSize((image.width * scale).roundToInt(), (rows * scale).roundToInt() - top),
                    filterQuality = FilterQuality.Medium,
                )
            }
        },
    )
}
