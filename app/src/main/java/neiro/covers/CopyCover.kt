package neiro.covers

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.core.content.getSystemService
import coil3.asDrawable
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.size.Size
import eu.kanade.tachiyomi.data.saver.Image
import eu.kanade.tachiyomi.data.saver.ImageSaver
import eu.kanade.tachiyomi.data.saver.Location
import eu.kanade.tachiyomi.util.system.getBitmapOrNull
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.model.Manga
import tachiyomi.i18n.MR
import java.io.IOException

/** Puts the cover of [manga] on the clipboard, as a picture. */
suspend fun Context.copyCover(manga: Manga) {
    try {
        val uri = withContext(Dispatchers.IO) {
            val request = ImageRequest.Builder(this@copyCover).data(manga).size(Size.ORIGINAL).build()
            val cover = imageLoader.execute(request).image?.asDrawable(resources)?.getBitmapOrNull()
                ?: throw IOException("No cover")
            ImageSaver(this@copyCover).save(Image.Cover(cover, manga.title, Location.Cache))
        }
        getSystemService<ClipboardManager>()!!.setPrimaryClip(ClipData.newUri(contentResolver, manga.title, uri))
        // Android 13 and up shows it itself
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.S_V2) toast(MR.strings.neiro_cover_copied)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        logcat(LogPriority.ERROR, e) { "Cover not copied" }
        toast(MR.strings.clipboard_copy_error)
    }
}
