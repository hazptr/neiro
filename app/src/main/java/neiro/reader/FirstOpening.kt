package neiro.reader

import android.graphics.BitmapFactory
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.ReaderViewModel
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.setting.ReadingMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import logcat.LogPriority
import mihon.data.cache.ChapterCache
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.model.Manga
import java.io.InputStream
import kotlin.math.abs
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * Looks at the shape of a series' pages the first time a reader opens it, for [AutomaticMode]. Pages on the device are
 * measured before the first one is drawn. Those that come from the network are as they come in, for the reader: none
 * is asked for, and [show] then changes the mode once, unless the reader has moved on.
 */
class FirstOpening internal constructor(
    private val modes: AutomaticMode,
    private val scope: CoroutineScope,
    private val state: StateFlow<ReaderViewModel.State>,
    private val show: (ReadingMode) -> Unit,
    private val measure: suspend (ReaderPage) -> PageSize?,
    private val wait: Duration,
) {

    constructor(
        modes: AutomaticMode,
        cache: ChapterCache,
        scope: CoroutineScope,
        state: StateFlow<ReaderViewModel.State>,
        show: (ReadingMode) -> Unit,
    ) : this(modes, scope, state, show, { measure(it, cache) }, WAIT)

    private var isStarted = false

    /**
     * [chapter] of [manga] is loaded and about to open on the page [at], by index. Returns once its mode is known or
     * can't be yet. Nothing is kept in [incognito]. The chapter stays loaded until the caller's coroutine has ended: by then
     * the reader holds it, or never will.
     */
    suspend fun opened(manga: Manga, chapter: ReaderChapter, at: Int, incognito: Boolean) {
        if (isStarted || !modes.needsShape(manga)) return
        isStarted = true
        // Else a reader closed meanwhile takes the file away while it's read
        chapter.ref()
        val opener = currentCoroutineContext().job
        val looked = CompletableDeferred<Unit>()
        // Undispatched starts even in a reader closed already, and gives the chapter back
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                val shape = withContext(Dispatchers.IO) { shapeOf(chapter, at, looked) }
                if (shape != null) {
                    logcat { "Pages look like $shape" }
                    if (!incognito) modes.remember(manga, shape)
                    withContext(Dispatchers.Main) { if (isAt(chapter, at)) show(modes.of(manga, shape)) }
                }
            } finally {
                looked.complete(Unit)
                withContext(NonCancellable + Dispatchers.Main) {
                    opener.join()
                    chapter.unref()
                }
            }
        }
        val _ = withTimeoutOrNull(wait) { looked.await() }
    }

    /** Null when there are too few pages to tell. */
    private suspend fun shapeOf(chapter: ReaderChapter, at: Int, looked: CompletableDeferred<Unit>): PageShape? {
        val pages = PageShapes.toMeasure(chapter.pages.orEmpty(), at)
        val sizes = ArrayList<PageSize>()
        val awaited = ArrayList<ReaderPage>()
        for (page in pages) {
            val size = measure(page)
            if (size == null) {
                awaited += page
            } else {
                sizes += size
                PageShapes.of(sizes, all = false)?.let { return it }
            }
        }
        if (awaited.isNotEmpty()) {
            looked.complete(Unit)
            var shape: PageShape? = null
            val _ = awaited.map(::measured).merge().firstOrNull { size ->
                if (size != null) sizes += size
                shape = PageShapes.of(sizes, all = false)
                shape != null
            }
            shape?.let { return it }
        }
        return PageShapes.of(sizes, all = true)
    }

    /** The size of [page] once it's in. */
    private fun measured(page: ReaderPage): Flow<PageSize?> = flow {
        page.statusFlow.first { it == Page.State.Ready }
        emit(measure(page))
    }

    /** Whether the reader is still about where it opened. */
    private fun isAt(chapter: ReaderChapter, at: Int): Boolean {
        val now = state.value
        // Nothing shown yet
        if (now.currentPage < 0) return true
        return now.currentChapter === chapter && abs(now.currentPage - 1 - at) <= MOVED_ON
    }

    private companion object {
        /** How long opening a chapter may take longer, the first time only. */
        val WAIT = 100.milliseconds

        /** Pages further on, by when the mode stays. */
        const val MOVED_ON = 3

        /** The size of [page] if it's on the device, by the start of its file. */
        suspend fun measure(page: ReaderPage, cache: ChapterCache): PageSize? = try {
            val open: (() -> InputStream)? = page.stream?.takeIf { page.status == Page.State.Ready }
                ?: page.imageUrl?.ifEmpty { null }?.let { cache.getImageFile(it) }?.let { file -> file::inputStream }
            open?.invoke()?.use { stream ->
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeStream(stream, null, bounds)
                PageSize(bounds.outWidth, bounds.outHeight).takeIf { it.width > 0 && it.height > 0 }
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            logcat(LogPriority.WARN, e) { "A page wasn't measured" }
            null
        }
    }
}
