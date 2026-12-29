package neiro.bgm

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.annotation.WorkerThread
import androidx.media3.common.C
import androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED
import androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.util.storage.DiskUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource

private const val CACHE_DIRECTORY = "bgm_media_cache"
private const val STREAM_SCHEME = "neiro-bgm"
private const val CACHE_SIZE = 64L * 1024 * 1024

/** How much of an upcoming track is fetched ahead, so it starts at once when its page comes up. */
private const val WARM_BYTES = 1024L * 1024

/** A track saved into a download larger than this is a broken origin, not music. */
private const val MAX_DOWNLOAD_BYTES = 256L * 1024 * 1024

/** How long a track that failed to load is left alone before it is tried again. */
private val FAILURE_BACKOFF = 10.minutes

/**
 * Media3 cache for source-provided audio tracks, filled as they stream and by warming the start of
 * upcoming ones. Downloaded tracks are read from storage and never stored here.
 *
 * Bounded and LRU-evicted; a track larger than the bound still streams, its oldest parts evicted as it
 * goes. Entries are keyed by a hash of the track id (the source and the page's music key), which is not safe in a
 * path; the request is built by the source each time the cache goes upstream, so the url it resolves to is never the
 * key.
 *
 * Each track goes upstream through one writer at a time: the player waits for a warm of its track to finish, and
 * for any other open of it, then reads what they stored instead of fetching it again beside them.
 */
@OptIn(UnstableApi::class)
@SingleIn(AppScope::class)
class BgmCache internal constructor(cache: Lazy<Cache>) {

    @Inject
    constructor(context: Context) : this(
        lazy {
            SimpleCache(
                File(context.cacheDir, CACHE_DIRECTORY),
                LeastRecentlyUsedCacheEvictor(CACHE_SIZE),
                StandaloneDatabaseProvider(context),
            )
        },
    )

    private val cache by cache

    /** Serialises warming so a track requested from several pages at once is fetched once. */
    private val lock = Mutex()

    /**
     * Tracks that recently failed to load. Warming is requested once per loaded page, so without
     * this a dead track would be requested again for every page of its chapter.
     */
    private val failedAt = ConcurrentHashMap<String, TimeSource.Monotonic.ValueTimeMark>()

    /** Cache keys the player has open, by how many of its data sources have them open. Guarded by [claims]. */
    private val streaming = HashMap<String, Int>()

    /** Cache keys being warmed, each with the latch released when its warm is done. Guarded by [claims]. */
    private val warming = HashMap<String, CountDownLatch>()

    private val claims = Any()

    fun keyOf(trackId: String): String = DiskUtil.hashKeyForDisk(trackId)

    fun recentlyFailed(trackId: String): Boolean {
        val mark = failedAt[trackId] ?: return false
        if (mark.elapsedNow() < FAILURE_BACKOFF) return true
        failedAt.remove(trackId, mark)
        return false
    }

    fun markFailed(trackId: String) {
        failedAt[trackId] = TimeSource.Monotonic.markNow()
    }

    /**
     * Forgets the stored bytes of a track whose playback failed with [errorCode] if that says they aren't music, such
     * as a login page sent in its place. Otherwise they would be read again on every retry and saved into downloads.
     */
    @WorkerThread
    fun dropUnplayable(trackId: String, errorCode: Int) {
        if (errorCode in ERROR_CODE_PARSING_CONTAINER_MALFORMED..ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED) {
            cache.removeResource(keyOf(trackId))
        }
    }

    /**
     * Streams [track] through the cache, filling it from upstream as it plays. Network requests are the
     * source's `musicRequest`, sent with its client.
     */
    fun dataSourceFactory(track: BgmTrack, source: HttpSource): DataSource.Factory = DataSource.Factory {
        // Blocking: a part another open of the track is writing is waited for, not fetched again beside it
        StreamingDataSource(
            cacheFactory(track, source).setFlags(CacheDataSource.FLAG_BLOCK_ON_CACHE).createDataSource(),
        )
    }

    /**
     * Marks its key as streaming while open, so warming leaves the track alone, and waits for a warm already
     * fetching it. Stores responses without a length too (the player asks not to): a replay of such a track then
     * comes from the cache instead of refetching a URL that may have expired.
     */
    private inner class StreamingDataSource(private val inner: CacheDataSource) : DataSource by inner {
        private var key: String? = null

        /** Not delegated by itself, as Java gives it a default. */
        override fun getResponseHeaders(): Map<String, List<String>> = inner.responseHeaders

        override fun open(dataSpec: DataSpec): Long {
            val key = dataSpec.key
            this.key = key
            if (key != null) {
                val warm = synchronized(claims) {
                    streaming.merge(key, 1, Int::plus)
                    warming[key]
                }
                try {
                    warm?.await()
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw InterruptedIOException().apply { initCause(e) }
                }
            }
            return inner.open(
                dataSpec.buildUpon()
                    .setFlags(dataSpec.flags and DataSpec.FLAG_DONT_CACHE_IF_LENGTH_UNKNOWN.inv())
                    .build(),
            )
        }

        override fun close() {
            try {
                inner.close()
            } finally {
                key?.let { key ->
                    synchronized(claims) {
                        streaming.computeIfPresent(key) { _, count -> (count - 1).takeIf { it > 0 } }
                    }
                }
                key = null
            }
        }
    }

    private fun cacheFactory(track: BgmTrack, source: HttpSource): CacheDataSource.Factory = CacheDataSource.Factory()
        .setCache(cache)
        .setUpstreamDataSourceFactory(upstreamFactory(track, source))

    private fun upstreamFactory(track: BgmTrack, source: HttpSource): DataSource.Factory {
        val page = checkNotNull(track.page) { "Not an online track" }
        return DataSource.Factory { MusicDataSource(source.client) { source.getMusicRequest(page) } }
    }

    /**
     * Stores the first [WARM_BYTES] of [track] (all of it if shorter) unless already there or the
     * player is streaming it.
     *
     * Never throws: audio is never worth failing a page load over.
     */
    suspend fun warm(track: BgmTrack, source: HttpSource) = withContext(Dispatchers.IO) {
        if (track.page == null) return@withContext
        val key = keyOf(track.id)
        try {
            if (!needsWarming(track.id, key)) return@withContext
            lock.withLock {
                if (!needsWarming(track.id, key)) return@withLock
                // Claimed with the player's check so the two never fetch the track side by side: a player already
                // streaming it is left to fill it, and one that opens from here on waits for this warm
                val done = synchronized(claims) {
                    if (streaming.containsKey(key)) null else CountDownLatch(1).also { warming[key] = it }
                } ?: return@withLock
                try {
                    val writer = CacheWriter(
                        cacheFactory(track, source).createDataSource(),
                        dataSpec(track, length = warmLength(key)),
                        null,
                        null,
                    )
                    try {
                        runInterruptible { writer.cache() }
                    } catch (e: Throwable) {
                        writer.cancel()
                        throw e
                    }
                } finally {
                    synchronized(claims) { warming.remove(key) }
                    done.countDown()
                }
                failedAt.remove(track.id)
            }
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            markFailed(track.id)
            logcat(LogPriority.WARN, e) { "[BGM] failed to warm track ${track.id}" }
        }
    }

    private fun needsWarming(trackId: String, key: String): Boolean =
        !recentlyFailed(trackId) && synchronized(claims) { !streaming.containsKey(key) } &&
            !cache.isCached(key, 0, warmLength(key))

    /** [WARM_BYTES], or the whole track when it is known to be shorter. */
    private fun warmLength(key: String): Long {
        val contentLength = ContentMetadata.getContentLength(cache.getContentMetadata(key))
        return if (contentLength == C.LENGTH_UNSET.toLong()) WARM_BYTES else minOf(WARM_BYTES, contentLength)
    }

    /**
     * Writes the whole of [track] to [output], using whatever of it is cached and fetching the
     * rest without storing it, so a long track does not push everything else out of the cache.
     *
     * Returns the media type the network gave for it, null when its start was cached. Throws on network errors and
     * for a track over [MAX_DOWNLOAD_BYTES].
     */
    suspend fun copyTo(track: BgmTrack, source: HttpSource, output: OutputStream): String? =
        withContext(Dispatchers.IO) {
            val dataSource = CacheDataSource.Factory()
                .setCache(cache)
                .setCacheWriteDataSinkFactory(null)
                .setUpstreamDataSourceFactory(upstreamFactory(track, source))
                .createDataSource()
            try {
                val length = dataSource.open(dataSpec(track, length = C.LENGTH_UNSET.toLong()))
                val fits = length == C.LENGTH_UNSET.toLong() || length <= MAX_DOWNLOAD_BYTES
                val mimeType = dataSource.responseHeaders["Content-Type"]?.firstOrNull()?.substringBefore(';')?.trim()
                val copied = fits && copyCapped(dataSource::read, output, MAX_DOWNLOAD_BYTES) {
                    coroutineContext.ensureActive()
                }
                if (!copied) throw IOException("Track too large to download")
                mimeType
            } finally {
                dataSource.close()
            }
        }

    private fun dataSpec(track: BgmTrack, length: Long): DataSpec = DataSpec.Builder()
        .setUri(streamUri(track))
        .setKey(keyOf(track.id))
        .setLength(length)
        .build()

    /** The stand-in uri of an online track; [MusicDataSource] puts the request's url in its place. */
    fun streamUri(track: BgmTrack): Uri = Uri.parse("$STREAM_SCHEME:${keyOf(track.id)}")
}
