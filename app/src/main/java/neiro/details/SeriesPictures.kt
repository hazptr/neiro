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
import eu.kanade.tachiyomi.data.track.TrackerManager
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
import neiro.covers.LinkedCoversWorker
import neiro.covers.coverAt
import neiro.covers.readPicture
import neiro.network.asStranger
import neiro.trackers.isOwnServer
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okio.buffer
import okio.source
import tachiyomi.core.common.util.system.ImageUtil
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.source.local.isLocal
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
 * too; those it replaces are kept as long as the editor may take that back. Its edit has the link it is from
 * ([SeriesEdits.cover]), if there is one to keep: a series with that and no cover is still to get it ([load]). A banner
 * from a file is one of its own beside those covers, named by the edit that has it, so rows of one series at two sources
 * can share it.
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
    private val trackers: TrackerManager,
    private val gone: GoneCovers,
    @AppCoroutineScope private val scope: CoroutineScope,
) {
    private val replaced get() = File(context.cacheDir, "neiro_edited_covers")
    private val banners: File
        get() = context.getExternalFilesDir(BANNERS) ?: File(context.filesDir, BANNERS)

    /** For addresses the user may not have given himself. */
    private val strangers by lazy { network.client.asStranger() }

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

    /** Gives [mangaId] the [cover], or the source's again. One with a [waiting] link gets that cover once it loads. */
    internal fun setCover(mangaId: Long, cover: OwnCover?, waiting: Edit<String>?) {
        val _ = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            inTurn {
                try {
                    replaced(mangaId, cover?.link?.let { Edit(it, cover.from) }) {
                        if (cover == null) {
                            coverCache.deleteCustomCover(mangaId)
                        } else {
                            val manga = getManga.await(mangaId) ?: return@replaced
                            cover.file.inputStream().use { coverCache.setCustomCoverToCache(manga, it) }
                        }
                        val _ = updateManga.awaitUpdateCoverLastModified(mangaId)
                    }
                } catch (e: IOException) {
                    logcat(LogPriority.ERROR, e) { "Couldn't store a cover" }
                }
                if (cover == null && waiting != null) {
                    gone.forget(waiting.value)
                    edits.change(mangaId) { it.copy(cover = waiting) }
                    LinkedCoversWorker.start(context)
                }
            }
        }
    }

    /**
     * Has Mihon [store] another cover for [manga], from [link] if it has one. A local series' goes into its folder, beside
     * what is given here.
     */
    suspend fun replace(manga: Manga, link: HttpUrl? = null, store: suspend () -> Unit) =
        if (manga.isLocal()) store() else replace(manga.id, link, store)

    /** Has Mihon [store] another cover for [mangaId], from [link] if it has one, or delete it. */
    suspend fun replace(mangaId: Long, link: HttpUrl? = null, store: suspend () -> Unit) =
        inTurn { replaced(mangaId, link?.let { Edit(it.toString()) }, store) }

    private suspend fun replaced(mangaId: Long, link: Edit<String>?, store: suspend () -> Unit) {
        // Whenever the app dies, no link is left beside a cover that isn't from there
        edits.change(mangaId) { it.copy(cover = null) }
        store()
        if (link != null && coverCache.hasCustomCover(mangaId)) {
            gone.forget(link.value)
            edits.change(mangaId) { it.copy(cover = link) }
        }
    }

    /**
     * Loads the cover that [mangaId] has only the [link] of, as after a restore. One it has got since stays, and none
     * comes where the link is gone. The backup may be anyone's.
     */
    internal suspend fun load(mangaId: Long, link: Edit<String>) = withContext(Dispatchers.IO) {
        val address = link.value.toHttpUrlOrNull() ?: throw IOException("No address")
        val cover = if (isOnServer(link)) ofServer(address) else strangers.coverAt(address, mostBytes = MOST_BYTES)
        val manga = getManga.await(mangaId) ?: return@withContext
        inTurn {
            edits.ifCover(mangaId, link) {
                if (!coverCache.hasCustomCover(mangaId)) store(manga, cover)
            }
            val _ = updateManga.awaitUpdateCoverLastModified(mangaId)
        }
    }

    private fun store(manga: Manga, cover: ByteArray) = try {
        coverCache.setCustomCoverToCache(manga, cover.inputStream())
    } catch (e: IOException) {
        // Half of it would count as one
        coverCache.deleteCustomCover(manga.id)
        throw e
    }

    /** The cover at [link] of the user's own server, by the source that has its login: that goes to no other site. */
    private suspend fun ofServer(link: HttpUrl): ByteArray {
        val source = sourcesOf(link).firstOrNull() ?: throw IOException("No source for it")
        return source.client.coverAt(link, headers = source.headers, mostBytes = MOST_BYTES)
    }

    private suspend fun sourcesOf(server: HttpUrl) = sources.getOnlineSources().filter { source ->
        val own = source.baseUrl.toHttpUrlOrNull()
        own?.scheme == server.scheme && own.host == server.host && own.port == server.port
    }

    private fun isOnServer(link: Edit<String>) = link.from?.let(trackers::isOwnServer) == true

    /** Whether the cover at [link] is on the user's own server, and one of [these] sources has the login for that. */
    internal suspend fun isServedBy(these: Set<Long>, link: Edit<String>): Boolean {
        val address = link.value.takeIf { isOnServer(link) }?.toHttpUrlOrNull() ?: return false
        return sourcesOf(address).any { it.id in these }
    }

    /** Nothing takes a cover back any more. */
    internal fun forgetReplaced() {
        val _ = scope.launch(start = CoroutineStart.UNDISPATCHED) { inTurn { val _ = replaced.deleteRecursively() } }
    }

    /** What the user picked, as a cover. Throws [IOException] when it is no picture. */
    internal suspend fun cover(from: PictureFrom): File = kept(from, replaced)

    /**
     * What the user picked, as a banner: what its edit says. That is the address of one given by its link, which a backup
     * can have, unless it has a key or the like in it or doesn't load for a stranger, as which a page asks for it. Throws
     * [IOException] when it is no picture.
     */
    internal suspend fun banner(from: PictureFrom): String {
        val isKeptAsLink = from is PictureFrom.Web && isLinkToKeep(from.address) &&
            isThere(from.copy(isStored = true))
        return if (isKeptAsLink) from.address else kept(from, banners).toUri().toString()
    }

    private suspend fun isThere(from: PictureFrom): Boolean = try {
        val _ = cover(from)
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        logcat(LogPriority.WARN, e) { "A banner doesn't load by its link" }
        false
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
            is PictureFrom.Web -> (if (from.isStored) strangers else network.client).coverAt(from.link)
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

        /** Six load at once, each twice in memory, and by themselves. */
        const val MOST_BYTES = 8L * 1024 * 1024
    }
}

/** Where a picture the user picked is. */
sealed interface PictureFrom {
    /** Its address, null for a file. */
    val address: String? get() = null

    data class Phone(val uri: Uri) : PictureFrom

    /** [isStored]: an edit or a source has it, which a backup may have brought; else the user or a tracker gives it now. */
    data class Web(val link: HttpUrl, val isStored: Boolean = false) : PictureFrom {
        override val address: String get() = link.toString()
    }

    /** At a source or the user's own server, whose client has the login. Its address goes nowhere else. */
    data class Source(override val address: String, val sourceId: Long) : PictureFrom
    data class Kept(val file: File) : PictureFrom

    companion object {
        /** The banner an edit has at [address], null for none. */
        fun at(address: String): PictureFrom? = when {
            address.startsWith("file:") -> address.toUri().path?.let { Kept(File(it)) }
            else -> address.toHttpUrlOrNull()?.let { Web(it, isStored = true) }
        }
    }
}
