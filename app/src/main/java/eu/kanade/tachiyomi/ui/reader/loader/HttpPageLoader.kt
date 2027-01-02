package eu.kanade.tachiyomi.ui.reader.loader

import eu.kanade.domain.chapter.model.toSChapter
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.ui.reader.model.DownloadStream
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import mihon.data.cache.ChapterCache
import neiro.bgm.ChapterAudioSupport
import java.io.FileNotFoundException
import java.util.concurrent.ConcurrentHashMap

/**
 * Loader used to load chapters from an online source.
 */
internal class HttpPageLoader(
    private val chapter: ReaderChapter,
    private val source: HttpSource,
    private val chapterCache: ChapterCache,
    private val chapterAudio: ChapterAudioSupport,
    private val appScope: CoroutineScope,
    private val canLoadAhead: () -> Boolean,
    /** Whether the viewer reads pages while they download. */
    private val streamsPages: () -> Boolean,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val isBeingRead: () -> Boolean,
) : PageLoader() {

    private val scope = CoroutineScope(SupervisorJob() + dispatcher + chapter.asker.context)
    private val planLock = Any()
    private var planJob: Job? = null
    private val downloadJobs = ConcurrentHashMap<Int, Job>()

    /** The page being read, which downloads are planned around. */
    @Volatile
    private var selectedIndex = -1

    /** The page the chapter opened on. It has the connection to itself while it's read, so it shows sooner. */
    @Volatile
    private var openedIndex = -1

    /** The pages a viewer asked for. */
    private val asked = ConcurrentHashMap.newKeySet<Int>()

    /** Whether a page failed before he came to the chapter. Its others then wait for him too. */
    @Volatile
    private var hasFailedAhead = false

    override var isLocal: Boolean = false

    /**
     * Returns the page list for a chapter. It tries to return the page list from the local cache,
     * otherwise fallbacks to network.
     */
    override suspend fun getPages(): List<ReaderPage> {
        val pages = neiro.home.AheadPages.take(chapter.chapter.id)
            ?: chapterCache.getPageList(chapter.chapter)
            ?: source.getPageList(chapter.chapter.toSChapter())
        return pages.mapIndexed { index, page ->
            // Don't trust sources and use our own indexing
            ReaderPage(index, page.url, page.imageUrl, page.musicKey)
        }
            .also {
                // Nothing loads ahead until the chapter is read, so a preloaded one only loads what the viewer asks
                // for, near where it's being read
                selectedIndex = minOf(chapter.requestedPage, it.lastIndex)
                openedIndex = selectedIndex
            }
    }

    /**
     * Loads a page through the queue. Handles re-enqueueing pages if they were evicted from the cache.
     */
    override suspend fun loadPage(page: ReaderPage) {
        asked += page.index
        withContext(dispatcher) {
            if (isLost(page)) page.status = Page.State.Queue
            awaitOpenedPage()
            val job = launchLoadOnce(page)
            if (!isBeingRead()) {
                // Loaded ahead, it may have stopped just before it was asked for
                job?.join()
                if (page.status is Page.State.Queue && !isBeingRead()) launchLoadOnce(page)
            }
        }
    }

    private suspend fun awaitOpenedPage() {
        if (selectedIndex == openedIndex) downloadJobs[openedIndex]?.join()
    }

    override fun onPageSelected(page: ReaderPage) {
        selectedIndex = page.index
        scope.launch {
            val isLost = isLost(page)
            synchronized(planLock) {
                // A newer selection plans instead, else this one would cancel its downloads
                if (page.index != selectedIndex) return@launch
                if (isLost) page.status = Page.State.Queue
                // Planning walks the whole chapter, so don't make the page being read wait on it
                launchLoadOnce(page)
                loadAround(page.index)
            }
        }
    }

    /**
     * Loads the chapter outwards from the page at [index], a few pages at once. Another starts whenever one is done, so
     * a slow page doesn't hold up those after it.
     */
    private fun loadAround(index: Int) {
        val pages = chapter.pages.orEmpty()
        // When loading ahead isn't allowed, only the pages around the one being read load
        val window = if (canLoadAhead()) pages.indices else (index - 1)..(index + LIMITED_PAGES_AHEAD)
        // Next before previous, as reading goes forward
        val order = (listOf(index, index + 1, index - 1) + (index + 2..pages.lastIndex) + (index - 2 downTo 0))
            .filter { it in window }
            .mapNotNull(pages::getOrNull)

        // Before its downloads, or it would start others in the place of those cancelled
        planJob?.cancel()
        // What's further along only makes way while nearer pages are missing. Cancelling on every page turn would
        // start the same downloads over and over in a fast scroll.
        val nearest = order.filter { it.status != Page.State.Ready }.take(NEAREST_PAGES).mapTo(HashSet()) { it.index }
        // Not removed: a cancelled download keeps its page's status until it ends, so a new one queues behind it
        downloadJobs.filterKeys { it !in nearest }.values.forEach { it.cancel() }

        // Until he leaves for another chapter, which gets the bandwidth
        planJob = plan(order, isBeingRead)
    }

    /**
     * Loads the start of the chapter while the one before it is still read, its first page alone as when it's opened. The
     * rest waits for [loadAround].
     */
    fun loadStart(): Unit = synchronized(planLock) {
        if (isBeingRead() || hasFailedAhead || !canLoadAhead()) return
        planJob?.cancel()
        val pages = chapter.pages.orEmpty().take(START_PAGES)
        selectedIndex = 0
        openedIndex = 0
        launchLoadOnce(pages.first())
        planJob = plan(pages) { canLoadAhead() && !hasFailedAhead }
    }

    /** Stops [loadStart], as pages of the chapter being read are missing again. */
    fun stopStart(): Unit = synchronized(planLock) {
        if (isBeingRead()) return
        planJob?.cancel()
        downloadJobs.filterKeys { it !in asked }.values.forEach { it.cancel() }
    }

    private fun plan(pages: List<ReaderPage>, goesOn: () -> Boolean) = scope.launch {
        awaitOpenedPage()
        val running = downloadJobs.values.filterTo(mutableSetOf()) { !it.isCancelled }
        for (page in pages) {
            while (running.size >= PARALLEL_PAGES) {
                select { running.forEach { job -> job.onJoin { running -= job } } }
            }
            if (!goesOn()) break
            synchronized(planLock) {
                // A newer plan may have cancelled this one just now, which a wait that is over doesn't notice
                ensureActive()
                launchLoadOnce(page)
            }?.let { running += it }
        }
    }

    /**
     * Whether [page] has to load again, as it failed or its image was evicted from the cache.
     */
    private suspend fun isLost(page: ReaderPage): Boolean {
        val imageUrl = page.imageUrl
        return page.status is Page.State.Error ||
            (page.status == Page.State.Ready && imageUrl != null && !chapterCache.isImageInCache(imageUrl))
    }

    /**
     * Retries a page. This method is only called from user interaction on the viewer.
     */
    override fun retryPage(page: ReaderPage) {
        chapter.asker.again()
        if (page.status is Page.State.Error) {
            page.status = Page.State.Queue
        }

        val pageIndex = page.index
        val previous = downloadJobs[pageIndex]?.also { it.cancel() }
        scope.launch {
            // Or its end would overwrite this load's status
            previous?.join()
            internalLoadPage(page, force = true)
        }
            .trackAsDownloadJob(pageIndex)
    }

    override fun recycle() {
        super.recycle()
        scope.cancel()
        downloadJobs.clear()

        // Cache current page list progress for online chapters to allow a faster reopen
        chapter.pages?.let { pages ->
            appScope.launch(Dispatchers.IO) {
                try {
                    // Convert to pages without reader information
                    val pagesToSave = pages.map { Page(it.index, it.url, it.imageUrl, it.musicKey) }
                    chapterCache.putPageList(chapter.chapter, pagesToSave)
                } catch (e: Throwable) {
                    if (e is CancellationException) {
                        throw e
                    }
                }
            }
        }
    }

    /**
     * Keeps [this] in [downloadJobs] under [pageIndex] until it completes. The entry is only removed if it still
     * points at this job, so a newer job for the same page isn't evicted by an older one finishing.
     */
    @IgnorableReturnValue
    private fun Job.trackAsDownloadJob(pageIndex: Int) = also { job ->
        downloadJobs[pageIndex] = job
        job.invokeOnCompletion { downloadJobs.remove(pageIndex, job) }
    }

    /**
     * Starts loading [page] unless it's already loaded or a load is already in flight for it. Claiming the slot and
     * starting the job has to be atomic, otherwise two plans can both launch the same page.
     */
    @IgnorableReturnValue
    private fun launchLoadOnce(page: ReaderPage): Job? {
        val pageIndex = page.index
        // A page already loading still counts as one of those loading at once. Not isActive, which is also false before a claimed job
        // starts.
        val (previous, isWaiting) = synchronized(page) {
            downloadJobs[pageIndex] to (page.status is Page.State.Queue || page.status is Page.State.Error)
        }
        if (previous != null && !previous.isCancelled && !previous.isCompleted) return previous
        if (previous == null && !isWaiting) return null

        // A cancelled download only puts its page back in the queue once it ends
        val job = scope.launch(start = CoroutineStart.LAZY) {
            previous?.join()
            if (page.status is Page.State.Queue || page.status is Page.State.Error) internalLoadPage(page)
        }
        val claimed = if (previous == null) {
            downloadJobs.putIfAbsent(pageIndex, job) == null
        } else {
            downloadJobs.replace(pageIndex, previous, job)
        }
        if (!claimed) {
            job.cancel()
            // Claimed elsewhere first, so hand back that job and it still counts
            return launchLoadOnce(page)
        }
        job.invokeOnCompletion { downloadJobs.remove(pageIndex, job) }
        job.start()
        return job
    }

    /**
     * Loads the page, retrieving the image URL and downloading the image if necessary.
     * Downloaded images are stored in the chapter cache.
     *
     * @param page the page whose source image has to be downloaded.
     */
    private suspend fun internalLoadPage(page: ReaderPage, force: Boolean = false) {
        val hadAddress = !page.imageUrl.isNullOrEmpty()
        try {
            if (!hadAddress) {
                page.status = Page.State.LoadPage
                page.imageUrl = source.getImageUrl(page)
            }
            val imageUrl = page.imageUrl!!

            val file = chapterCache.getImageFile(imageUrl).takeUnless { force } ?: run {
                // Together, so a viewer can't attach a stream after this took the page's
                val live = synchronized(page) {
                    // Also for a page loaded ahead of what the viewer asks for, which it may come to before it's in
                    if (page.downloadStream == null && streamsPages()) page.downloadStream = DownloadStream()
                    page.status = Page.State.DownloadImage
                    page.downloadStream
                }
                try {
                    chapterCache.putImage(imageUrl, source.getImage(page), live)
                        .also { live?.finish() }
                } catch (e: Throwable) {
                    live?.finish(e)
                    throw e
                }
            }

            page.downloadStream = null
            page.stream = {
                try {
                    file.inputStream()
                } catch (e: FileNotFoundException) {
                    // Gone from the cache since, so it's fetched again and shown once it's back
                    page.status = Page.State.Queue
                    launchLoadOnce(page)
                    throw e
                }
            }
            page.endLoad(Page.State.Ready)
            // After the image and beside the next pages, so a track never delays a page
            chapterAudio.preload(scope, page, source)
        } catch (e: Throwable) {
            page.downloadStream = null
            // It may have expired by the time he comes to the page
            if (!hadAddress && page.index !in asked && !isBeingRead()) page.imageUrl = null
            // Also when not a CancellationException, as cancelling the call fails its read with an IOException
            if (e is CancellationException || !currentCoroutineContext().isActive) {
                // Downloads get cancelled when the reader moves away, so a cancelled page isn't an error. Put it back in
                // the queue, otherwise it's stuck in a state no later pass will pick up.
                page.endLoad(Page.State.Queue)
                currentCoroutineContext().ensureActive()
                throw e
            }
            val isRead = isBeingRead()
            if (!isRead) hasFailedAhead = true
            page.endLoad(if (isRead || page.index in asked) Page.State.Error(e) else Page.State.Queue)
        }
    }

    /** Together, or who sees [state] and asks for the page again gets this download, which does nothing more. */
    private suspend fun ReaderPage.endLoad(state: Page.State) {
        val job = currentCoroutineContext().job
        synchronized(this) {
            downloadJobs.remove(index, job)
            status = state
        }
    }
}

private const val LIMITED_PAGES_AHEAD = 4
private const val PARALLEL_PAGES = 5
private const val NEAREST_PAGES = 12

/** Of the next chapter. Fewer than [NEAREST_PAGES], or opening it would drop some of them. */
private const val START_PAGES = 10
