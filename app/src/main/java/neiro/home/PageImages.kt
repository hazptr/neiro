package neiro.home

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.util.LruCache
import androidx.core.graphics.scale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.OutputStream

/** The saved pictures in memory, by file name: one just taken is there before its file is written. */
internal object PageImages {

    /** The one shown and those beside it. */
    private val images = LruCache<String, Bitmap>(KEPT)

    fun get(file: File): Bitmap? = images.get(file.name)

    fun put(file: File, bitmap: Bitmap) {
        images.put(file.name, bitmap)
    }

    /** [file]'s picture, read when it isn't in memory; null when the file is gone. */
    suspend fun load(file: File): Bitmap? = get(file) ?: withContext(Dispatchers.IO) {
        val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.HARDWARE }
        BitmapFactory.decodeFile(file.path, options)?.also { put(file, it) }
    }

    /**
     * How wide what is page in [page]'s picture is by its height, from the file's header alone when it isn't in memory;
     * null without a picture.
     */
    fun shapeOf(page: SavedPage): Float? {
        val file = page.file ?: return null
        val (width, height) = get(file)?.let { it.width to it.height } ?: run {
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            val _ = BitmapFactory.decodeFile(file.path, size)
            size.outWidth to size.outHeight
        }
        if (width <= 0 || height <= 0) return null
        return with(page.crop) { ((right - left) * width / ((bottom - top) * height)).toFloat() }
    }

    /** Has room for [count] pictures, as many as are on screen: the reader opens from the one in memory. */
    fun keep(count: Int) = images.resize(maxOf(count, KEPT))

    /** Writes the picture in [from] into [to], no wider than a tray needs. */
    fun shrink(from: File, to: File) {
        val image = BitmapFactory.decodeFile(from.path) ?: throw IOException("No picture in ${from.name}")
        val small = if (image.width <= SMALL) image else image.scale(SMALL, image.height * SMALL / image.width)
        to.outputStream().use { if (!write(small, it)) throw IOException("Can't write ${to.name}") }
    }

    /** Writes [bitmap] as the saved pictures are. */
    fun write(bitmap: Bitmap, out: OutputStream): Boolean {
        @Suppress("DEPRECATION")
        val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            Bitmap.CompressFormat.WEBP
        }
        return bitmap.compress(format, QUALITY, out)
    }

    private const val KEPT = 4
    private const val SMALL = 540
    private const val QUALITY = 82
}
