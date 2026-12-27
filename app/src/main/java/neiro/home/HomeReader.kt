package neiro.home

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.ViewGroup
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import ca.mpreg.webgpuviewer.viewer.ImageViewerContinuousState
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import eu.kanade.domain.base.BasePreferences
import eu.kanade.domain.source.interactor.GetIncognitoState
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.core.security.SecurityPreferences
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.viewer.Viewer
import eu.kanade.tachiyomi.ui.reader.viewer.pager.PagerPageHolder
import eu.kanade.tachiyomi.ui.reader.viewer.pager.PagerViewer
import eu.kanade.tachiyomi.ui.reader.viewer.webgpu.WebGpuViewer
import eu.kanade.tachiyomi.ui.reader.viewer.webtoon.WebtoonAdapter
import eu.kanade.tachiyomi.ui.reader.viewer.webtoon.WebtoonViewer
import eu.kanade.tachiyomi.util.system.readerBackgroundColor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import logcat.LogPriority
import mihon.core.metro.metroGraph
import neiro.downloads.OwnDownloads
import neiro.place.PlaceReader
import neiro.place.ReadMark
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Home's side of the reader: keeps the page a series is left on ([SavedPages]), and opens the reader from Home on that
 * page, its picture growing into place and staying until the page itself is there. Browse's preview opens it at its own
 * place the same way, without a picture ([openAt]).
 */
object HomeReader {

    private const val FROM_HOME = "neiro_from_home"

    /** Pictures are finished after the reader is gone. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val order = Mutex()
    private val inWork = MutableStateFlow(0)

    /** Whether a page is about to be kept, which Home waits a moment for. */
    val keeping: Flow<Boolean> = inWork.map { it > 0 }.distinctUntilChanged()

    /** What the reader is handed: too big for an intent, and only for when it first opens. */
    private class Opening(
        val mangaId: Long,
        val chapterId: Long,
        val top: SavedPage.StripTop?,
        val picture: Picture?,
        val at: Long = SystemClock.elapsedRealtime(),
    )

    private class Picture(val image: Bitmap, val crop: PageCrop, val frame: Rect)

    private var opening: Opening? = null

    /**
     * Opens [series]' next chapter from Home, where [image], the page it was left on, is at [frame] in the window. The
     * picture goes along only when it is of that chapter; without it the reader opens there plainly.
     */
    fun open(context: Context, series: HomeSeries, image: Bitmap?, frame: Rect?) {
        val page = series.page?.takeIf { it.chapterId == series.chapterId }
        when {
            page == null ->
                context.startActivity(ReaderActivity.newIntent(context, series.mangaId, series.chapterId))
            image != null && frame != null -> open(context, page, image, frame)
            else -> openAt(context, page.mangaId, page.chapterId, page.page, page.top)
        }
    }

    /** Opens [page]'s chapter there, from its picture [image], which is at [frame] in the window. */
    fun open(context: Context, page: SavedPage, image: Bitmap, frame: Rect) {
        val intent = ReaderActivity.newIntent(context, page.mangaId, page.chapterId)
        if (!frame.isEmpty) {
            opening = Opening(page.mangaId, page.chapterId, page.top, Picture(image, page.crop, frame))
            intent.putExtra(FROM_HOME, true)
        }
        context.startActivity(intent)
    }

    /** Opens a chapter on [page], by index, or as a strip with [top] at the top of the screen. */
    fun openAt(context: Context, mangaId: Long, chapterId: Long, page: Int, top: SavedPage.StripTop?) {
        opening = Opening(mangaId, chapterId, top, picture = null)
        context.startActivity(
            ReaderActivity.newIntent(context, mangaId, chapterId)
                .putExtra(FROM_HOME, true)
                // The reader's own saved place, which wins over the stored one
                .putExtra("page_index", page),
        )
    }

    /** From `ReaderActivity.onCreate`: [viewer] gives the viewer it shows. */
    fun attach(activity: ReaderActivity, viewer: () -> Viewer?) {
        val session = Session(activity, viewer)
        activity.lifecycle.addObserver(session)
        OwnDownloads.readerOpened(activity)
        val opened = opening?.takeIf {
            activity.intent.getBooleanExtra(FROM_HOME, false) &&
                it.mangaId == activity.viewModel.mangaId &&
                SystemClock.elapsedRealtime() - it.at < 5_000
        }
        opening = null
        val fromHome = activity.intent.getBooleanExtra(FROM_HOME, false)
        if (fromHome) fade(activity, open = true)
        session.comeBack()
        if (fromHome && opened != null) session.arrive(opened)
    }

    /** From `ReaderActivity.finish`: a reader opened on Home's picture fades back to it. */
    fun onFinish(activity: ReaderActivity) {
        if (activity.intent.getBooleanExtra(FROM_HOME, false)) fade(activity, open = false)
    }

    private fun fade(activity: Activity, open: Boolean) {
        val enter = if (open) R.anim.neiro_home_reader_enter else R.anim.neiro_home_stay
        val exit = if (open) R.anim.neiro_home_stay else R.anim.neiro_home_reader_exit
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            activity.overrideActivityTransition(
                if (open) Activity.OVERRIDE_TRANSITION_OPEN else Activity.OVERRIDE_TRANSITION_CLOSE,
                enter,
                exit,
            )
        } else {
            @Suppress("DEPRECATION")
            activity.overridePendingTransition(enter, exit)
        }
    }

    /** One open reader. */
    private class Session(
        private val activity: ReaderActivity,
        private val viewer: () -> Viewer?,
    ) : DefaultLifecycleObserver {

        private val graph = activity.metroGraph<HomeReaderGraph>()
        private val viewModel = activity.viewModel
        private val marks = ReaderMarks()

        /** Null until known, which keeps nothing. */
        private var incognito: Boolean? = null

        /** The chapters that were already read when they were opened: looking something up doesn't move the picture. */
        private val readBefore = HashMap<Long, Boolean>()

        init {
            activity.lifecycleScope.launch {
                val manga = viewModel.state.map { it.manga }.filterNotNull().first()
                incognito = graph.getIncognitoState.await(manga.source)
            }
            viewModel.state.map { it.currentChapter }
                .distinctUntilChanged()
                .filterNotNull()
                .onEach { chapter ->
                    val isFirst = readBefore.isEmpty()
                    marks.opened(
                        chapterId = chapter.chapter.id,
                        page = if (isFirst) chapter.requestedPage else viewModel.openedOn[chapter.chapter.id] ?: 0,
                        now = SystemClock.elapsedRealtime(),
                    )
                    if (chapter.chapter.id !in readBefore) {
                        // A strip runs on into the next chapter, whose first page counts before this is told
                        readBefore[chapter.chapter.id] =
                            chapter.chapter.read && (isFirst || (chapter.pages?.size ?: 0) > 1)
                    }
                    if (!isFirst) changed(chapter)
                }
                .launchIn(activity.lifecycleScope)
        }

        private var change: Job? = null

        /** Another chapter: its first screen, once it's there, in case the app never gets to say goodbye. */
        private fun changed(chapter: ReaderChapter) {
            change?.cancel()
            change = activity.lifecycleScope.launch {
                delay(1.seconds)
                if (viewModel.state.value.currentChapter == chapter) keep()
            }
        }

        override fun onResume(owner: LifecycleOwner) {
            marks.resumed(SystemClock.elapsedRealtime())
        }

        override fun onPause(owner: LifecycleOwner) {
            change?.cancel()
            keep()
        }

        /** Keeps the page on screen, unless it mustn't be. */
        private fun keep() {
            try {
                val state = viewModel.state.value
                val manga = state.manga ?: return
                val chapter = state.currentChapter ?: return
                if (!mayKeep(manga, incognito)) return
                if (readBefore[chapter.chapter.id] != false) return
                val started = TimeSource.Monotonic.markNow()
                val background = activity.readerBackgroundColor(activity.settingsViewModel.general.value.theme)
                val shot = viewer()?.let { PageShot.take(it, chapter, background) } ?: return
                val took = started.elapsedNow()
                val read = marks.of(
                    chapterId = chapter.chapter.id,
                    page = shot.page,
                    offset = shot.top?.offset ?: 0.0,
                    at = Clock.System.now().toEpochMilliseconds(),
                    now = SystemClock.elapsedRealtime(),
                )
                val now = chapter.chapter
                inWork.update { it + 1 }
                scope.launch {
                    val done = AtomicBoolean()
                    val onKept = {
                        if (!done.getAndSet(true)) {
                            inWork.update { it - 1 }
                            logcat { "Home: page taken in $took, there after ${started.elapsedNow()}" }
                        }
                    }
                    try {
                        order.withLock { store(manga, now, read, shot, onKept) }
                    } finally {
                        onKept()
                    }
                }
            } catch (e: Exception) {
                // Never in the way of leaving the reader
                logcat(LogPriority.WARN, e) { "Home: the page wasn't taken" }
            }
        }

        private fun mayKeep(manga: Manga, incognito: Boolean?): Boolean = SavedPages.mayKeep(
            mangaId = manga.id,
            incognito = if (graph.basePreferences.incognitoMode.get()) true else incognito,
            secureScreen = graph.securityPreferences.secureScreen.get(),
        )

        private suspend fun store(
            manga: Manga,
            chapter: Chapter,
            read: ReadMark,
            shot: PageShot,
            onKept: () -> Unit,
        ) {
            try {
                val pages = graph.savedPages
                // A chapter only opened, or one far ahead: the picture of where the user is stays
                val place = graph.placeReader.of(manga, open = chapter to read)
                if (!place.isAt(chapter.id)) {
                    // Finished: Home goes on with the next chapter, which has no page yet
                    if (chapter.read) pages.drop(listOf(manga.id))
                    return
                }
                val rendered = if (shot.isStrip) null else shot.render() ?: return
                if (!mayKeep(manga, graph.getIncognitoState.await(manga.source))) return
                val file = rendered?.let { pages.newFile(manga.id).also { file -> PageImages.put(file, it.bitmap) } }
                pages.save(
                    SavedPage(
                        mangaId = manga.id,
                        chapterId = chapter.id,
                        share = shot.share,
                        page = chapter.lastPageRead,
                        top = shot.top,
                        crop = rendered?.crop ?: PageCrop.FULL,
                        file = file,
                        savedAt = read.at,
                    ),
                    onKept = onKept,
                ) { out ->
                    check(PageImages.write(rendered!!.pixels(), out)) { "Can't write the picture" }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logcat(LogPriority.WARN, e) { "Home: the page wasn't kept" }
            }
        }

        /** Grows Home's picture into place over the reader and takes it away once the page itself is on screen. */
        fun arrive(opening: Opening) {
            val picture = opening.picture
            if (picture == null) {
                opening.top?.let { goTo(opening.chapterId, it) }
                return
            }
            val decor = activity.window.decorView as ViewGroup
            val overlay = ArrivingPage(activity, picture.image, picture.crop, picture.frame)
            decor.addView(overlay, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            activity.lifecycleScope.launch {
                try {
                    launch { overlay.grow() }
                    val _ = withTimeoutOrNull(ARRIVE_WAIT) {
                        restore(opening.chapterId, opening.top) { overlay.touched }
                        // The page draws once before the picture on top goes
                        repeat(2) { awaitFrame() }
                        overlay.awaitGrown()
                    }
                    overlay.fade()
                } finally {
                    decor.removeView(overlay)
                }
            }
        }

        /** A reader the system closed and opened again: a strip goes back to the very place it was at. */
        fun comeBack() {
            val registry = activity.savedStateRegistry
            val was = registry.consumeRestoredStateForKey(STATE)
            registry.registerSavedStateProvider(STATE) {
                val chapter = viewModel.state.value.currentChapter
                val top = chapter?.let { current -> viewer()?.let { PageShot.topOf(it, current) } }
                if (top == null) {
                    Bundle.EMPTY
                } else {
                    Bundle().apply {
                        putLong(CHAPTER, chapter.chapter.id)
                        putInt(PAGE, top.page)
                        putDouble(OFFSET, top.offset)
                    }
                }
            }
            if (was == null || was.isEmpty) return
            goTo(was.getLong(CHAPTER), SavedPage.StripTop(was.getInt(PAGE), was.getDouble(OFFSET)))
        }

        private fun goTo(chapterId: Long, top: SavedPage.StripTop) {
            activity.lifecycleScope.launch {
                val _ = withTimeoutOrNull(ARRIVE_WAIT) { restore(chapterId, top) }
            }
        }

        /** Returns once the page the reader opened on shows, in a strip at the very place it was left. */
        private suspend fun restore(chapterId: Long, top: SavedPage.StripTop?, isTouched: () -> Boolean = { false }) {
            while (!isTouched()) {
                val chapter = viewModel.state.value.currentChapter
                val current = viewer()
                if (chapter != null && chapter.chapter.id == chapterId && current != null) {
                    val done = when (current) {
                        is WebtoonViewer -> restoreStrip(current, chapter, top)
                        is PagerViewer -> (0 until current.pager.childCount).map(current.pager::getChildAt)
                            .any { it is PagerPageHolder && it.left == current.pager.scrollX && PageShot.hasImage(it) }
                        is WebGpuViewer -> restoreSurface(current, chapter, top)
                        else -> true
                    }
                    if (done) return
                }
                if (viewModel.state.value.initError != null) return
                delay(FRAME)
            }
        }

        private var placed = false

        /** [restoreStrip] for the high quality renderer, which also has pagers. */
        private fun restoreSurface(viewer: WebGpuViewer, chapter: ReaderChapter, top: SavedPage.StripTop?): Boolean {
            val current = viewer.currentPage ?: return false
            val strip = viewer.viewerState as? ImageViewerContinuousState
            if (strip == null || top == null) return current.isDecoded
            if (strip.isPanning || strip.isFlinging) return true
            if ((current as? WebGpuViewer.ViewerReaderPage)?.page?.index != top.page) {
                // It opens on the last page read, below the topmost one
                if (!placed) chapter.pages?.getOrNull(top.page)?.let(viewer::moveToPage) ?: return true
                placed = true
                return false
            }
            val height = strip.getPage(0)?.let(strip::getPageSlotHeight) ?: 0f
            if (!current.isDecoded || height <= 0) return false
            strip.scrollBy((top.offset * height).toFloat() - strip.scrollY)
            strip.invalidate()
            return true
        }

        /** Moves the strip to [top]; false while the page there isn't loaded, so its height isn't known. */
        private fun restoreStrip(viewer: WebtoonViewer, chapter: ReaderChapter, top: SavedPage.StripTop?): Boolean {
            val recycler = viewer.recycler
            val manager = recycler.layoutManager as? LinearLayoutManager ?: return true
            if (recycler.height == 0 || recycler.childCount == 0) return false
            val index = top?.page ?: chapter.requestedPage
            val position = (recycler.adapter as? WebtoonAdapter)?.items.orEmpty()
                .indexOfFirst { it is ReaderPage && it.chapter == chapter && it.index == index }
            if (position < 0) return true
            if (recycler.scrollState != RecyclerView.SCROLL_STATE_IDLE) return true
            val view = manager.findViewByPosition(position)
            if (view == null || !placed) {
                placed = true
                manager.scrollToPositionWithOffset(position, 0)
                return false
            }
            if (!PageShot.hasImage(view) || view.isLayoutRequested) return false
            if (top != null) {
                manager.scrollToPositionWithOffset(position, -(top.offset * view.height).roundToInt())
            }
            return true
        }
    }

    private const val STATE = "neiro_home"
    private const val CHAPTER = "chapter"
    private const val PAGE = "page"
    private const val OFFSET = "offset"

    private val FRAME = 16.milliseconds
    private val ARRIVE_WAIT = 10.seconds
}

/** What was read of each chapter in one open reader. The times called now are the clock's since the device started. */
internal class ReaderMarks {
    /** Since when the current chapter is on screen. */
    private var since = 0L

    /** The page each chapter opened on, by index: another one, or a scrolled strip, says it was read in. */
    private val openedOn = HashMap<Long, Int>()

    fun resumed(now: Long) {
        since = now
    }

    /** Another chapter is the current one. */
    fun opened(chapterId: Long, page: Int, now: Long) {
        since = now
        openedOn.putIfAbsent(chapterId, page)
    }

    /** The mark of the current chapter, left on [page] with [offset] of it scrolled past. */
    fun of(chapterId: Long, page: Int, offset: Double, at: Long, now: Long) = ReadMark(
        chapterId = chapterId,
        at = at,
        duration = (now - since).coerceAtLeast(1),
        moved = page != openedOn[chapterId] || offset > MOVED,
    )
}

/** A strip scrolled by less of a page than this wasn't. */
private const val MOVED = 0.02

/** What [HomeReader] needs of the app. */
@ContributesTo(AppScope::class)
interface HomeReaderGraph {
    val savedPages: SavedPages
    val placeReader: PlaceReader
    val getIncognitoState: GetIncognitoState
    val basePreferences: BasePreferences
    val securityPreferences: SecurityPreferences
}
