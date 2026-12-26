package neiro.covers

import eu.kanade.tachiyomi.data.cache.CoverCache
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.model.Manga
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.minutes

/** What [LibraryCoversWorker] does: gets the library's covers that aren't stored. */
internal class CoverLoading(
    private val library: suspend () -> List<Manga>,
    /** A series as it is now. */
    private val current: suspend (Long) -> Manga?,
    private val coverCache: CoverCache,
    /** Stores a series' cover in [coverCache]. */
    private val fetch: suspend (Manga) -> Unit,
    private val isImage: (File) -> Boolean,
) {

    /** Asks once for each missing cover, of [sources] only if set. [attempt]: how often this work was started before. */
    suspend fun run(sources: Set<Long>?, attempt: Int = 0) {
        // Whatever keeps ending it, not forever
        if (attempt >= MAX_ATTEMPTS) return
        val groups = coversToLoad(library(), sources, ::isStored)
        val stored = AtomicInteger()
        loadInGroups(groups) { series -> load(series).also { if (it) stored.incrementAndGet() } }
        logcat { "Stored ${stored.get()} of ${groups.sumOf { it.size }} covers from ${groups.size} sources" }
    }

    /** Whether the cover of [series] is there now, or no longer wanted. */
    private suspend fun load(series: Manga): Boolean = try {
        // As it is now, like the library's cells ask for it: the fetcher then makes one request for both
        val manga = current(series.id)
        if (manga == null || !manga.favorite || isStored(manga)) {
            true
        } else {
            withTimeoutOrNull(TIMEOUT) {
                fetch(manga)
                isStoredWell(manga)
            } == true
        }
    } catch (e: Throwable) {
        currentCoroutineContext().ensureActive()
        logcat(LogPriority.WARN, e) { "No cover for ${series.id}" }
        false
    }

    private fun isStored(manga: Manga): Boolean =
        coverCache.hasCustomCover(manga.id) || coverCache.getCoverFile(manga.thumbnailUrl)?.exists() == true

    private fun isStoredWell(manga: Manga): Boolean {
        val file = coverCache.getCoverFile(manga.thumbnailUrl)?.takeIf { it.exists() } ?: return false
        if (isImage(file)) return true
        // A page in place of the picture, which would stay: it may be another with the source or in a while
        val _ = file.delete()
        return false
    }

    internal companion object {
        const val MAX_ATTEMPTS = 20

        /** Enough for a source's own rate limit and a Cloudflare check. */
        val TIMEOUT = 1.minutes
    }
}
