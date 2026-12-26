package neiro.home

import android.content.Context
import android.net.NetworkCapabilities
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.base.BasePreferences
import eu.kanade.domain.chapter.model.toSChapter
import eu.kanade.domain.source.interactor.GetIncognitoState
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.util.system.connectivityManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import logcat.LogPriority
import mihon.data.cache.ChapterCache
import neiro.downloads.NotOnSource
import neiro.live.isSold
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.interactor.GetChapter
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.source.service.SourceManager
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * Loads the start of the chapter Continue opens into the reader's caches, so its first page is there at once. Writes no
 * history and no progress.
 */
@Inject
@SingleIn(AppScope::class)
class LoadAhead(
    private val context: Context,
    private val basePreferences: BasePreferences,
    private val getIncognitoState: GetIncognitoState,
    private val getManga: GetManga,
    private val getChapter: GetChapter,
    private val sourceManager: SourceManager,
    private val downloadManager: DownloadManager,
    chapterCache: ChapterCache,
) {
    private val start = ChapterStart(chapterCache)

    /** Returns once the start of [series]' next chapter is there, has failed, or may not be loaded now. */
    suspend fun load(series: HomeSeries) = withContext(Dispatchers.IO) {
        if (start.isDone(series.chapterId)) return@withContext
        val manga = getManga.await(series.mangaId) ?: return@withContext
        val chapter = getChapter.await(series.chapterId) ?: return@withContext
        val source = sourceManager.get(manga.source) as? HttpSource ?: return@withContext
        val conditions = Conditions(
            unmetered = isUnmetered(),
            downloadedOnly = basePreferences.downloadedOnly.get(),
            incognito = getIncognitoState.await(manga.source),
            stored = chapter.url in NotOnSource.kept(manga) || downloadManager.isChapterDownloadedOnDisk(
                chapter.name,
                chapter.scanlator,
                chapter.url,
                manga.title,
                source,
            ),
            sold = chapter.isSold(Clock.System.now()),
        )
        if (conditions.allow) start.load(chapter, source, series.page?.top?.page)
    }

    private fun isUnmetered(): Boolean {
        val connectivity = context.connectivityManager
        val network = connectivity.getNetworkCapabilities(connectivity.activeNetwork) ?: return false
        return network.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
            network.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    /** What decides whether a source may be asked for a chapter nobody opened. */
    internal data class Conditions(
        val unmetered: Boolean,
        val downloadedOnly: Boolean,
        val incognito: Boolean,
        /** On the device: there is nothing to load. */
        val stored: Boolean,
        /** Its source won't give it for free. */
        val sold: Boolean,
    ) {
        val allow: Boolean get() = unmetered && !downloadedOnly && !incognito && !stored && !sold
    }
}

/** Loads the first pages the reader shows of a chapter, once for each, whether that worked or not. */
internal class ChapterStart(private val cache: ChapterCache) {

    private val done = ConcurrentHashMap.newKeySet<Long>()

    fun isDone(chapterId: Long): Boolean = chapterId in done

    /** From where [chapter] was left, in a strip from the topmost page on screen, [top]. Goes on after being cancelled. */
    suspend fun load(chapter: Chapter, source: HttpSource, top: Int?) {
        if (isDone(chapter.id)) return
        try {
            val pages = AheadPages.peek(chapter.id)
                ?: (cache.getPageList(chapter) ?: source.getPageList(chapter.toSChapter()))
                    .mapIndexed { index, page -> Page(index, page.url, page.imageUrl, page.musicKey) }
                    .also { AheadPages.put(chapter.id, it) }
            val from = minOf(top ?: chapter.lastPageRead, chapter.lastPageRead, pages.lastIndex).coerceAtLeast(0)
            for (page in pages.drop(from).take(PAGES)) {
                val url = page.imageUrl?.ifEmpty { null } ?: source.getImageUrl(page).also { page.imageUrl = it }
                if (!cache.isImageInCache(url)) {
                    val _ = cache.putImage(url, source.getImage(page))
                }
            }
        } catch (e: Throwable) {
            // Also when cancelling failed a request with an exception of its own
            currentCoroutineContext().ensureActive()
            logcat(LogPriority.WARN, e) { "Home: chapter ${chapter.id} wasn't loaded ahead" }
        }
        val _ = done.add(chapter.id)
    }

    private companion object {
        const val PAGES = 3
    }
}

/**
 * The page list of the chapter loaded ahead, for the reader's page loader. For minutes, not in [ChapterCache], which
 * keeps one for an hour: sources sign image addresses, and the pages after the first would fail with an old list.
 */
object AheadPages {
    private class Kept(val chapterId: Long, val pages: List<Page>, val at: Instant)

    private var kept: Kept? = null

    @Synchronized
    internal fun put(chapterId: Long, pages: List<Page>, now: Instant = Clock.System.now()) {
        if (pages.isNotEmpty()) kept = Kept(chapterId, pages, now)
    }

    @Synchronized
    internal fun peek(chapterId: Long, now: Instant = Clock.System.now()): List<Page>? =
        kept?.takeIf { it.chapterId == chapterId && now - it.at < FRESH }?.pages

    /** The pages of the chapter [chapterId], once: the reader stores its own list from then on. */
    @Synchronized
    fun take(chapterId: Long, now: Instant = Clock.System.now()): List<Page>? {
        val pages = peek(chapterId, now)
        if (kept?.chapterId == chapterId) kept = null
        return pages
    }

    private val FRESH = 5.minutes
}
