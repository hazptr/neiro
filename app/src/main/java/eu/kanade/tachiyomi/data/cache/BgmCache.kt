package eu.kanade.tachiyomi.data.cache

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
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
import neiro.bgm.BgmTrack
import neiro.bgm.MusicDataSource
import neiro.bgm.copyCapped
import tachiyomi.core.common.util.system.logcat
import java.io.File
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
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
 * goes. Entries are keyed by a hash of the track id (the page's music key), which is not safe in a path; the
 * request is built by the source each time the cache goes upstream, so the url it resolves to is never the key.
 */
@OptIn(UnstableApi::class)
@Inject
@SingleIn(AppScope::class)
class BgmCache(
    private val context: Context,
) {

    private val cache by lazy {
        SimpleCache(
            File(context.cacheDir, CACHE_DIRECTORY),
            LeastRecentlyUsedCacheEvictor(CACHE_SIZE),
            StandaloneDatabaseProvider(context),
        )
    }

    /** Serialises warming so a track requested from several pages at once is fetched once. */
    private val lock = Mutex()

    /**
     * Tracks that recently failed to load. Warming is requested once per loaded page, so without
     * this a dead track would be requested again for every page of its chapter.
     */
    private val failedAt = ConcurrentHashMap<String, TimeSource.Monotonic.ValueTimeMark>()

    /** Cache keys the player has open, by how many of its data sources have them open. */
    private val streaming = ConcurrentHashMap<String, Int>()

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
     * Streams [track] through the cache, filling it from upstream as it plays. Network requests are the
     * source's `musicRequest`, sent with its client.
     */
    fun dataSourceFactory(track: BgmTrack, source: HttpSource): DataSource.Factory = DataSource.Factory {
        StreamingDataSource(cacheFactory(track, source).createDataSource())
    }

    /**
     * Marks its key as streaming while open, so warming leaves the track alone, and stores responses
     * without a length too (the player asks not to): a loop of such a track then replays from the
     * cache instead of refetching a URL that may have expired.
     */
    private inner class StreamingDataSource(private val inner: CacheDataSource) : DataSource by inner {
        private var key: String? = null

        override fun open(dataSpec: DataSpec): Long {
            key = dataSpec.key?.also { streaming.merge(it, 1, Int::plus) }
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
                key?.let { streaming.computeIfPresent(it) { _, count -> (count - 1).takeIf { it > 0 } } }
                key = null
            }
        }
    }

    private fun cacheFactory(track: BgmTrack, source: HttpSource): CacheDataSource.Factory = CacheDataSource.Factory()
        .setCache(cache)
        .setUpstreamDataSourceFactory(upstreamFactory(track, source))

    private fun upstreamFactory(track: BgmTrack, source: HttpSource): DataSource.Factory {
        val page = checkNotNull(track.page) { "Not an online track" }
        val http = OkHttpDataSource.Factory(source.client)
        return DataSource.Factory { MusicDataSource(http.createDataSource()) { source.getMusicRequest(page) } }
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
                val length = warmLength(key)
                val missingFrom = cache.getCachedLength(key, 0, length).coerceAtLeast(0)
                // Another writer holds the missing part; fetching it here would not store it
                val span = cache.startReadWriteNonBlocking(key, missingFrom, length - missingFrom) ?: return@withLock
                if (span.isHoleSpan) cache.releaseHoleSpan(span)
                val writer = CacheWriter(
                    cacheFactory(track, source).createDataSource(),
                    dataSpec(track, length = length),
                    null,
                    null,
                )
                try {
                    runInterruptible { writer.cache() }
                } catch (e: Throwable) {
                    writer.cancel()
                    throw e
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
        !recentlyFailed(trackId) && !streaming.containsKey(key) && !cache.isCached(key, 0, warmLength(key))

    /** [WARM_BYTES], or the whole track when it is known to be shorter. */
    private fun warmLength(key: String): Long {
        val contentLength = ContentMetadata.getContentLength(cache.getContentMetadata(key))
        return if (contentLength == C.LENGTH_UNSET.toLong()) WARM_BYTES else minOf(WARM_BYTES, contentLength)
    }

    /**
     * Writes the whole of [track] to [output], using whatever of it is cached and fetching the
     * rest without storing it, so a long track does not push everything else out of the cache.
     *
     * Returns false for a track over [MAX_DOWNLOAD_BYTES]; network errors are thrown.
     */
    suspend fun copyTo(track: BgmTrack, source: HttpSource, output: OutputStream): Boolean =
        withContext(Dispatchers.IO) {
            val dataSource = CacheDataSource.Factory()
                .setCache(cache)
                .setCacheWriteDataSinkFactory(null)
                .setUpstreamDataSourceFactory(upstreamFactory(track, source))
                .createDataSource()
            try {
                val length = dataSource.open(dataSpec(track, length = C.LENGTH_UNSET.toLong()))
                val fits = length == C.LENGTH_UNSET.toLong() || length <= MAX_DOWNLOAD_BYTES
                val copied = fits && copyCapped(dataSource::read, output, MAX_DOWNLOAD_BYTES) {
                    coroutineContext.ensureActive()
                }
                if (!copied) logcat(LogPriority.WARN) { "[BGM] track ${track.id} too large to download" }
                copied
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
