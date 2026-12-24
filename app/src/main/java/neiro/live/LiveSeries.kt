package neiro.live

import android.content.Context
import dev.zacsweers.metro.Inject
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.loader.ChapterLoader
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import logcat.LogPriority
import mihon.core.metro.AppCoroutineScope
import mihon.data.cache.ChapterCache
import mihon.domain.source.interactor.UpdateMangaFromRemote
import neiro.bgm.ChapterAudioSupport
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ContentAccess
import tachiyomi.domain.chapter.model.NoChaptersException
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import kotlin.time.Instant

/** What a [LiveSeries] loads with. */
@Inject
class LiveLoaders(
    val context: Context,
    @AppCoroutineScope val appScope: CoroutineScope,
    val getManga: GetManga,
    val getChapters: GetChaptersByMangaId,
    val updateFromRemote: UpdateMangaFromRemote,
    val downloadManager: DownloadManager,
    val downloadProvider: DownloadProvider,
    val chapterCache: ChapterCache,
    val chapterAudio: ChapterAudioSupport,
    val pageByPage: PageByPage,
) {
    fun isDownloaded(manga: Manga, chapter: Chapter): Boolean =
        downloadManager.isChapterDownloaded(chapter.name, chapter.scanlator, chapter.url, manga.title, manga.source)
}

/** A series as its source has it, through the reader's own page loader. It never writes history or progress. */
class LiveSeries(private val mangaId: Long, private val source: Source, private val loaders: LiveLoaders) {

    private var details: Deferred<Result<Unit>>? = null

    @Volatile
    private var refresh: Job? = null
    private var readerChapter: ReaderChapter? = null

    /**
     * Has the chapters stored, once for everyone who asks. A series seen before, whose details a source's list takes
     * back, starts from the ones stored and gets the new ones meanwhile.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun prepare(scope: CoroutineScope): Deferred<Result<Unit>> {
        details?.let { running ->
            val usable = !running.isCancelled && (!running.isCompleted || running.getCompleted().isSuccess)
            if (usable) return running
        }
        return scope.async(Dispatchers.IO) {
            try {
                val manga = loaders.getManga.await(mangaId) ?: error("Series $mangaId is gone")
                if (loaders.getChapters.await(mangaId).isEmpty()) {
                    fetch(manga)
                } else if (!manga.initialized) {
                    refresh = scope.launch(Dispatchers.IO) {
                        try {
                            fetch(manga)
                        } catch (e: Exception) {
                            currentCoroutineContext().ensureActive()
                            logcat(LogPriority.WARN, e) { "Newer details of series $mangaId failed" }
                        }
                    }
                }
                Result.success(Unit)
            } catch (e: Throwable) {
                currentCoroutineContext().ensureActive()
                Result.failure(e)
            }
        }.also { details = it }
    }

    private suspend fun fetch(manga: Manga) {
        val update = loaders.updateFromRemote(
            source = source,
            manga = manga,
            updateDetails = !manga.initialized,
            updateChapters = true,
        )
        // A cancelled update comes back as a failure
        currentCoroutineContext().ensureActive()
        val _ = update.getOrThrow()
    }

    /** The page [index] of the chapter [chapterId] once its image is there, and how many pages that has. */
    suspend fun page(scope: CoroutineScope, chapterId: Long, index: Int): Pair<ReaderPage, Int> {
        prepare(scope).await().getOrThrow()
        val chapter = withContext(Dispatchers.IO) { loaders.getChapters.await(mangaId) }.find { it.id == chapterId }
            ?: throw NoChaptersException()
        val target = ReaderChapter(chapter).also { it.ref() }
        readerChapter = target
        ChapterLoader(
            context = loaders.context,
            downloadManager = loaders.downloadManager,
            downloadProvider = loaders.downloadProvider,
            chapterCache = loaders.chapterCache,
            chapterAudio = loaders.chapterAudio,
            appScope = loaders.appScope,
            // This page, no more
            canLoadAhead = { false },
            isBeingRead = { it === readerChapter },
            manga = loaders.getManga.await(mangaId) ?: error("Series $mangaId is gone"),
            source = source,
        ).loadChapter(target)
        val pages = target.pages.orEmpty()
        val page = pages[index.coerceIn(0, pages.lastIndex)]
        // A loader goes on until it's stopped
        val loading = scope.launch { target.pageLoader!!.loadPage(page) }
        try {
            val end = page.statusFlow.first { it is Page.State.Ready || it is Page.State.Error }
            if (end is Page.State.Error) throw end.error
        } finally {
            loading.cancel()
        }
        return page to pages.size
    }

    fun stop() {
        details?.cancel()
        refresh?.cancel()
        details = null
        readerChapter?.unref()
        readerChapter = null
    }
}

/** The first of [chapters] that isn't sold, as far as its source says; when all are, the first. */
internal fun firstFree(chapters: List<Chapter>, now: Instant): Chapter? =
    chapters.firstOrNull { !it.isSold(now) } ?: chapters.firstOrNull()

/** Whether its source says that it can't be read for free, or not yet. */
internal fun Chapter.isSold(now: Instant): Boolean = when (val access = contentAccess) {
    ContentAccess.Open -> SOLD_MARKS.any { it in name }
    ContentAccess.Unlocked -> false
    ContentAccess.Locked -> true
    is ContentAccess.Scheduled -> access.unlockAt > now
}

/**
 * What extensions put in the name of a chapter that is sold, not free yet or gone, when they have no field for it: a
 * lock, banknotes, an hourglass, clocks and no entry signs.
 */
private val SOLD_MARKS = listOf(
    "\uD83D\uDD12",
    "\uD83D\uDCB4",
    "\uD83D\uDCB5",
    "\u23F3",
    "\uD83D\uDD50",
    "\uD83D\uDD51",
    "\uD83D\uDEAB",
    "\u26D4",
)

/** The pages the loader gets after the one on screen when it doesn't load the whole chapter. */
private const val PAGES_AHEAD = 4
