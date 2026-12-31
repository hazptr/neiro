package neiro.details

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.net.toUri
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.manga.interactor.UpdateManga
import eu.kanade.tachiyomi.data.cache.CoverCache
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.source.online.HttpSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import logcat.LogPriority
import mihon.core.metro.AppCoroutineScope
import neiro.covers.coverAt
import neiro.covers.readPicture
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okio.buffer
import okio.source
import tachiyomi.core.common.util.system.ImageUtil
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.source.service.SourceManager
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
 * too; those it replaces are kept as long as the editor may take that back. A banner from a file
 * is one of its own beside those covers, named by the edit that has it, so rows of one series at two sources can share it.
 */
@Inject
@SingleIn(AppScope::class)
class SeriesPictures(
    private val context: Context,
    private val coverCache: CoverCache,
    private val getManga: GetManga,
    private val updateManga: UpdateManga,
    private val network: NetworkHelper,
    private val sources: SourceManager,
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

    /** Tells one cover the user gave [mangaId] from another, as it is once all given till now is stored. */
    internal fun coverNow(mangaId: Long): Deferred<Any> = scope.async(start = CoroutineStart.UNDISPATCHED) {
        inTurn { coverCache.getCustomCoverFile(mangaId).run { lastModified() to length() } }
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

    /**
     * What the user picked, as a banner: what its edit says. That is the address of one given by its link, which a backup
     * can have. Throws [IOException] when it is no picture.
     */
    internal suspend fun banner(from: PictureFrom): String {
        if (from !is PictureFrom.Web) return kept(from, banners).toUri().toString()
        val _ = cover(from)
        return from.link.toString()
    }

    /** The picture [from] somewhere, to be looked at until the editor is closed; null when it doesn't load. */
    internal suspend fun picture(from: PictureFrom): Picture? = try {
        withContext(Dispatchers.IO) {
            val file = (from as? PictureFrom.Kept)?.file ?: cover(from)
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, size)
            Picture(file, size.outWidth.takeIf { it > 0 }, size.outHeight.takeIf { it > 0 })
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // An extension's client throws what it likes
        logcat(LogPriority.WARN, e) { "A picture for a series didn't load" }
        null
    }

    private suspend fun kept(from: PictureFrom, folder: File): File = withContext(Dispatchers.IO) {
        val bytes = when (from) {
            is PictureFrom.Phone -> read(from.uri)
            is PictureFrom.Web -> network.client.coverAt(from.link)
            is PictureFrom.Source -> ofSource(from)
            is PictureFrom.Kept -> from.file.readBytes()
        }
        if (bytes == null || ImageUtil.findImageType { bytes.inputStream() } == null) throw IOException("Not an image")
        newFile(folder).apply { writeBytes(bytes) }
    }

    private fun read(uri: Uri): ByteArray? = context.contentResolver.openInputStream(uri)?.source()?.buffer()?.use {
        it.readPicture()
    }

    private suspend fun ofSource(from: PictureFrom.Source): ByteArray? {
        coverCache.getCoverFile(from.address)?.takeIf { it.exists() }?.let { return it.readBytes() }
        val link = from.address.toHttpUrlOrNull() ?: return read(from.address.toUri())
        val source = sources.get(from.sourceId) as? HttpSource ?: return network.client.coverAt(link)
        return source.client.coverAt(link, headers = source.headers)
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

    /** At a source or the user's own server, whose client has the login. Its address goes nowhere else. */
    data class Source(val address: String, val sourceId: Long) : PictureFrom
    data class Kept(val file: File) : PictureFrom

    companion object {
        /** The banner an edit has at [address], null for none. */
        fun at(address: String): PictureFrom? = when {
            address.startsWith("file:") -> address.toUri().path?.let { Kept(File(it)) }
            else -> address.toHttpUrlOrNull()?.let(::Web)
        }
    }
}
