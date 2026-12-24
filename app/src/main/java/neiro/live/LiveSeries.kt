package neiro.live

import android.content.Context
import android.os.SystemClock
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.mutableStateMapOf
import dev.zacsweers.metro.Inject
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.loader.ChapterLoader
import eu.kanade.tachiyomi.ui.reader.loader.PageLoader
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import logcat.LogPriority
import mihon.core.metro.AppCoroutineScope
import mihon.data.cache.ChapterCache
import mihon.domain.source.interactor.UpdateMangaFromRemote
import neiro.bgm.ChapterAudioSupport
import neiro.home.HomeReader
import neiro.home.SavedPage
import neiro.library.ContinueChapter
import neiro.uploads.ChapterListFilter
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ContentAccess
import tachiyomi.domain.chapter.model.NoChaptersException
import tachiyomi.domain.chapter.service.getChapterSort
import tachiyomi.domain.history.interactor.GetHistory
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import kotlin.time.Clock
import kotlin.time.Instant

/** What a [LiveSeries] loads with. */
@Inject
class LiveLoaders(
    val context: Context,
    @AppCoroutineScope val appScope: CoroutineScope,
    val getManga: GetManga,
    val getChapters: GetChaptersByMangaId,
    val getHistory: GetHistory,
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

/**
 * One series in the preview: its details, the chapter it starts at and that chapter's pages, through the reader's own
 * page loader, starting [from] a given place or where he stopped. It never writes history or progress. Main
 * thread only.
 */
class LiveSeries(
    val mangaId: Long,
    val source: Source,
    private val loaders: LiveLoaders,
    private val from: Start? = null,
) {

    /** A chapter and a page in it to start at; without one, where he stopped or the first chapter. */
    data class Start(val chapterId: Long, val page: Int)

    sealed interface State {
        data object Loading : State
        data object NoChapters : State
        data class Failed(val error: Throwable, val chapter: Chapter?) : State

        /** [pages] from the one he stopped on; [continuing] when he has read some of the series. */
        data class Ready(
            val chapter: Chapter,
            val pages: List<ReaderPage>,
            val continuing: Boolean,
            val loader: PageLoader,
        ) : State
    }

    private val mutableState = MutableStateFlow<State>(State.Loading)
    val state: StateFlow<State> = mutableState.asStateFlow()

    /** Whether the pages of [manga], which this is, are separate ones; those of a strip run on. */
    fun isPaged(manga: Manga): Boolean = loaders.pageByPage.isPaged(manga)

    /** The list its pages are in, another screen's own when they are only part of that. */
    var listState = LazyListState()

    /** Height over width of the pages decoded so far, so they keep their place while off screen. */
    val ratios = mutableStateMapOf<Int, Float>()

    private val mutableReached = MutableStateFlow<Int?>(null)

    /** The page on screen, as an index in the whole chapter. */
    var reached: Int? by mutableReached::value

    /** Where the pages' list starts in the window. */
    var listTop = 0f

    /** The reader was opened from here, so the place he stopped at has moved. */
    var stale = false

    /** Whether the list has been put at the chapter's heading, past the description. */
    var placed = false

    private var details: Deferred<Result<Unit>>? = null

    @Volatile
    private var refresh: Job? = null
    private var job: Job? = null
    private var readerChapter: ReaderChapter? = null
    private var startedAt = 0L
    private var firstShown = false

    /** Loading before its turn: the page list and one image. */
    private var early = false
    private var scope: CoroutineScope? = null

    /** It's on screen: loads it, or goes on with what [startEarly] began. */
    fun start(scope: CoroutineScope) {
        early = false
        startedAt = SystemClock.elapsedRealtime()
        load(scope)
    }

    /** Its turn may come next: loads the page list and the image of the page it starts at, and nothing more. */
    fun startEarly(scope: CoroutineScope) {
        if (early) return
        early = true
        startedAt = SystemClock.elapsedRealtime()
        load(scope)
    }

    private fun load(scope: CoroutineScope) {
        if (job?.isActive == true || (state.value is State.Ready && readerChapter != null)) return
        this.scope = scope
        if (state.value !is State.Ready) mutableState.value = State.Loading
        job = scope.launch {
            var chapter: Chapter? = null
            try {
                prepare(scope).await().getOrThrow()
                log("details")
                val (picked, continuing) = withContext(Dispatchers.IO) { pick() } ?: throw NoChaptersException()
                chapter = picked
                val ready = load(picked, continuing)
                mutableState.value = ready
                log("page list")
                if (early) {
                    val page = ready.pages.firstOrNull { it.index == reached } ?: ready.pages.first()
                    ready.loader.loadPage(page)
                    page.awaitEnd()
                    log("early image")
                }
            } catch (e: Throwable) {
                currentCoroutineContext().ensureActive()
                logcat(LogPriority.WARN, e) { "Preview of series $mangaId failed" }
                release()
                mutableState.value = if (e is NoChaptersException) State.NoChapters else State.Failed(e, chapter)
            }
        }
    }

    fun retry() {
        scope?.let(::start)
    }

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
                            log("newer details")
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

    /** Returns once nothing more loads: the pages the loader gets around the one on screen are there, or failed. */
    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun awaitLoaded() {
        val ready = state.first { it != State.Loading } as? State.Ready ?: return
        mutableReached.filterNotNull()
            .mapLatest { at -> ready.pages.filter { it.index in at - 1..at + PAGES_AHEAD }.forEach { it.awaitEnd() } }
            .first()
    }

    private suspend fun ReaderPage.awaitEnd() {
        val _ = statusFlow.first { it is Page.State.Ready || it is Page.State.Error }
    }

    /** Next to the one on screen: stops the pages, unless it only loads early. */
    fun rest() {
        if (!early) stop(keepDetails = true)
    }

    /** Stops the pages, and the details too unless [keepDetails]. */
    fun stop(keepDetails: Boolean = false) {
        job?.cancel()
        job = null
        early = false
        if (!keepDetails && (details?.isActive == true || refresh?.isActive == true)) {
            details?.cancel()
            refresh?.cancel()
            details = null
        }
        release()
    }

    private fun release() {
        readerChapter?.unref()
        readerChapter = null
    }

    /** The chapter to show and whether that's carrying on; null without chapters. */
    private suspend fun pick(): Pair<Chapter, Boolean>? {
        val manga: Manga = loaders.getManga.await(mangaId) ?: return null
        val all = loaders.getChapters.await(mangaId)
        if (from != null) all.firstOrNull { it.id == from.chapterId }?.let { return it to true }
        val last = loaders.getHistory.await(mangaId).filter { it.readAt != null }.maxByOrNull { it.readAt!! }
        val listed = loaders.getChapters.await(mangaId, applyScanlatorFilter = true)
        val shown = ChapterListFilter.apply(listed, manga, keepId = last?.chapterId) { it }
            .sortedWith(getChapterSort(manga, sortDescending = false))
        val lastChapter = last?.let { history -> all.firstOrNull { it.id == history.chapterId } }
        if (lastChapter != null) {
            val next = ContinueChapter.of(shown, all, lastChapter.id, lastChapter.chapterNumber)
            return (next ?: lastChapter) to true
        }
        // Read before it had a history, as migrated series are
        if (shown.any { it.read }) {
            val next = shown.drop(shown.indexOfLast { it.read } + 1).firstOrNull() ?: shown.last()
            return next to true
        }
        val first = firstFree(shown, Clock.System.now()) ?: return null
        return first to (first.lastPageRead > 0)
    }

    private suspend fun load(chapter: Chapter, continuing: Boolean): State.Ready {
        val manga = loaders.getManga.await(mangaId) ?: error("Series $mangaId is gone")
        val target = ReaderChapter(chapter).also { it.ref() }
        readerChapter = target
        ChapterLoader(
            context = loaders.context,
            downloadManager = loaders.downloadManager,
            downloadProvider = loaders.downloadProvider,
            chapterCache = loaders.chapterCache,
            chapterAudio = loaders.chapterAudio,
            appScope = loaders.appScope,
            // Only the pages around the one on screen
            canLoadAhead = { false },
            isBeingRead = { it === readerChapter },
            manga = manga,
            source = source,
        ).loadChapter(target)
        val pages = target.pages.orEmpty()
        val stopped = if (chapter.read) 0 else chapter.lastPageRead
        val start = (from?.takeIf { it.chapterId == chapter.id }?.page ?: stopped).coerceIn(0, pages.lastIndex)
        return State.Ready(chapter, pages.drop(start), continuing, target.pageLoader!!)
    }

    /** Opens the reader where this is, a strip with its page at the same height on the screen. */
    fun read(context: Context) {
        val ready = state.value as? State.Ready ?: return
        val page = reached ?: ready.pages.first().index
        HomeReader.openAt(context, mangaId, ready.chapter.id, page, topOfScreen(ready))
    }

    /** The place in the strip at the top of the screen, which the reader fills and the list may not. */
    private fun topOfScreen(ready: State.Ready): SavedPage.StripTop? {
        val layout = listState.layoutInfo
        val edge = -(listTop + layout.beforeContentPadding)
        val item = layout.visibleItemsInfo.firstOrNull { it.key is Int && it.offset + it.size > edge } ?: return null
        val index = item.key as Int
        if (item.offset <= edge) return SavedPage.StripTop(index, ((edge - item.offset) / item.size).toDouble())
        // What's round the list covers the page before
        val above = ratios[index - 1]?.let { it * layout.viewportSize.width }
        if (index == ready.pages.first().index || above == null) return SavedPage.StripTop(index, 0.0)
        return SavedPage.StripTop(index - 1, (1.0 - (item.offset - edge) / above).coerceIn(0.0, 1.0))
    }

    /** The first page is on screen. */
    fun onShown() {
        if (firstShown) return
        firstShown = true
        log("first page")
    }

    private fun log(step: String) {
        logcat { "[live] $mangaId $step after ${SystemClock.elapsedRealtime() - startedAt} ms" }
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
