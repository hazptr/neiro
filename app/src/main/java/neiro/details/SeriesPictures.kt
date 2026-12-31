package neiro.details

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.manga.interactor.UpdateManga
import eu.kanade.tachiyomi.data.cache.CoverCache
import eu.kanade.tachiyomi.network.NetworkHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import logcat.LogPriority
import mihon.core.metro.AppCoroutineScope
import neiro.covers.coverAt
import okhttp3.HttpUrl
import tachiyomi.core.common.util.system.ImageUtil
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.interactor.GetManga
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.time.Duration.Companion.hours

@ContributesTo(AppScope::class)
interface SeriesPicturesGraph {
    val seriesPictures: SeriesPictures
}

/**
 * The covers and banners the user gives series in the editor. A cover becomes Mihon's custom one, for a local series
 * too; those it replaces are kept as long as the editor may take that back. A banner is a file of its own beside those
 * covers, named by the edit that has it, so rows of one series at two sources can share it.
 */
@Inject
@SingleIn(AppScope::class)
class SeriesPictures(
    private val context: Context,
    private val coverCache: CoverCache,
    private val getManga: GetManga,
    private val updateManga: UpdateManga,
    private val network: NetworkHelper,
    private val edits: SeriesEditStore,
    @AppCoroutineScope private val scope: CoroutineScope,
) {
    private val replaced get() = File(context.cacheDir, "neiro_edited_covers")
    private val banners: File
        get() = context.getExternalFilesDir(BANNERS) ?: File(context.filesDir, BANNERS)

    /** First come, first served, so the last cover given stays. */
    private val covers = Mutex()

    /** The cover the user gave [mangaId], as a file that stays when it gets another. */
    internal suspend fun coverOf(mangaId: Long): File? = inTurn {
        coverCache.getCustomCoverFile(mangaId).takeIf { it.exists() }?.copyTo(newFile(replaced))
    }

    /** Gives [mangaId] the [cover], or the source's again. */
    internal fun setCover(mangaId: Long, cover: File?) {
        val _ = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            inTurn {
                try {
                    if (cover == null) {
                        coverCache.deleteCustomCover(mangaId)
                    } else {
                        val manga = getManga.await(mangaId) ?: return@inTurn
                        cover.inputStream().use { coverCache.setCustomCoverToCache(manga, it) }
                    }
                    val _ = updateManga.awaitUpdateCoverLastModified(mangaId)
                } catch (e: IOException) {
                    logcat(LogPriority.ERROR, e) { "Couldn't store a cover" }
                }
            }
        }
    }

    /** Nothing takes a cover back any more. */
    internal fun forgetReplaced() {
        val _ = scope.launch(start = CoroutineStart.UNDISPATCHED) { inTurn { val _ = replaced.deleteRecursively() } }
    }

    /** What the user picked, as a cover. Throws [IOException] when it is no picture. */
    internal suspend fun cover(from: PictureFrom): File = kept(from, replaced)

    /** What the user picked, as a banner: what its edit says. */
    internal suspend fun banner(from: PictureFrom): String = kept(from, banners).toUri().toString()

    private suspend fun kept(from: PictureFrom, folder: File): File = withContext(Dispatchers.IO) {
        val bytes = when (from) {
            is PictureFrom.Phone -> context.contentResolver.openInputStream(from.uri)?.use { it.readBytes() }
            is PictureFrom.Web -> network.client.coverAt(from.link)
        }
        if (bytes == null || ImageUtil.findImageType { bytes.inputStream() } == null) throw IOException("Not an image")
        newFile(folder).apply { writeBytes(bytes) }
    }

    /** Deletes the banners no series has any more. One just given may not be stored yet. */
    suspend fun sweepBanners() = withContext(Dispatchers.IO) {
        val old = System.currentTimeMillis() - 1.hours.inWholeMilliseconds
        val files = banners.listFiles { file -> file.lastModified() < old }.orEmpty().ifEmpty { return@withContext }
        val used = edits.bannerFiles()
        files.filterNot { it.toUri().toString() in used }.forEach { val _ = it.delete() }
    }

    private suspend fun <T> inTurn(block: suspend () -> T): T =
        covers.withLock { withContext(Dispatchers.IO) { block() } }

    private fun newFile(folder: File) = File(folder.apply { mkdirs() }, UUID.randomUUID().toString())

    private companion object {
        const val BANNERS = "banners/custom"
    }
}

/** Where a picture the user picked is. */
sealed interface PictureFrom {
    data class Phone(val uri: Uri) : PictureFrom
    data class Web(val link: HttpUrl) : PictureFrom
}
