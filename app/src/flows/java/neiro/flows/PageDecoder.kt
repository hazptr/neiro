package neiro.flows

import android.graphics.Bitmap
import coil3.decode.DecodeResult
import eu.kanade.tachiyomi.data.coil.ImageDecoder
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import tachiyomi.core.common.util.system.ImageUtil
import java.io.InputStream
import kotlin.coroutines.Continuation

/** Every page is one dot: the decoder of the reader's pages is only built for phones. */
@Implements(ImageDecoder::class, isInAndroidSdk = false)
class PageDecoder {
    @Implementation
    @Suppress("UnusedParameter")
    fun decode(then: Continuation<DecodeResult>): Any = DecodeResult(
        ImageDecoder.StripsImage(listOf(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888))),
        isSampled = false,
    )
}

/** Its files are PNG: what tells them apart is only built for phones too. */
@Implements(ImageUtil::class, isInAndroidSdk = false)
class PageKind {
    @Implementation
    @Suppress("UnusedParameter")
    fun findImageType(stream: InputStream): ImageUtil.ImageType? = ImageUtil.ImageType.PNG
}
