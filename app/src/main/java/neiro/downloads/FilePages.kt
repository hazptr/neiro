package neiro.downloads

import android.content.Context
import android.graphics.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.scale
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.util.lang.compareToCaseInsensitiveNaturalOrder
import mihon.core.archive.archiveReader
import tachiyomi.core.common.util.system.ImageUtil
import java.io.InputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.time.Instant
import ca.mpreg.imagedecoder.ImageDecoder as NativeImageDecoder

/** The pages of the downloaded chapter [file], in the reader's order. Reads the storage, and throws when that fails. */
internal class FilePages(private val context: Context, private val file: UniFile) {

    /** By name; those of a folder with their files. */
    private val pages: List<Pair<String, UniFile?>> = if (file.isDirectory) {
        file.listFiles().orEmpty().filter { it.isFile && ImageUtil.isImage(it.name) }.map { it.name.orEmpty() to it }
    } else {
        file.archiveReader(context).use { reader ->
            reader.useEntries { entries ->
                entries.filter { it.isFile && ImageUtil.isImage(it.name) }.map { it.name to null }.toList()
            }
        }
    }.sortedWith { a, b -> a.first.compareToCaseInsensitiveNaturalOrder(b.first) }

    val count: Int get() = pages.size

    val date: Instant? = file.lastModified().takeIf { it > 0 }?.let(Instant::fromEpochMilliseconds)

    /** The top of page [at], for a picture [width] pixels wide; null without one, or when it is no picture. */
    fun page(at: Int, width: Int): ImageBitmap? {
        val (name, image) = pages.getOrNull(at) ?: return null
        if (image != null) return image.openInputStream().use { PageThumb.of(it, width) }
        return file.archiveReader(context).use { reader ->
            reader.getInputStream(name)?.use { PageThumb.of(it, width) }
        }
    }
}

/** Small pictures of pages. */
internal object PageThumb {
    /** The top of a page (a long strip's first screen), [width] pixels wide or less. */
    fun of(page: InputStream, width: Int): ImageBitmap? = NativeImageDecoder.open(page).use { decoder ->
        val whole = decoder.width
        val height = decoder.height
        if (whole <= 0 || height <= 0) return null
        var sample = 1
        while (whole / (sample * 2) >= width) sample *= 2
        val top = decoder.decodeToBitmap(Rect(0, 0, whole, min(height, whole * 3 / 2)), sample)
        // Many are in memory at once
        val small = if (top.width > width) top.scale(width, max(1, top.height * width / top.width)) else top
        small.asImageBitmap()
    }
}
