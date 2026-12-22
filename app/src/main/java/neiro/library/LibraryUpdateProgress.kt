package neiro.library

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.library.model.LibraryManga

/**
 * The library update running in this process, for the views' progress rings: each view's share of its queued series
 * the update is done with, for the views with series still to update. Empty while none runs.
 */
object LibraryUpdateProgress {

    private val state = MutableStateFlow<Map<Long, Float>>(emptyMap())

    /** Each view's progress, from 0 to 1, for the views with series still to update. */
    val progress: StateFlow<Map<Long, Float>> = state.asStateFlow()

    @Volatile
    private var run: Run? = null

    /** Runs [update] over [queue], the series the library update job queued, publishing its progress until it ends. */
    suspend fun <T> track(queue: List<LibraryManga>, update: suspend () -> T): T {
        logcat(LogPriority.DEBUG) { "Library update: ${queue.size} series queued" }
        val parents = try {
            LibraryViews.instance.categoryParents.get()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Library update: no nesting for the progress rings" }
            emptyMap()
        }
        val started = Run(queue.associate { it.id to it.categories }, parents)
        synchronized(started) {
            run = started
            state.value = started.progress()
        }
        return try {
            update()
        } finally {
            synchronized(started) {
                run = null
                state.value = emptyMap()
            }
        }
    }

    /**
     * The update is done with the series [mangaId], updated or skipped. Counts and publishes under the run's lock, so
     * concurrent sources publish their counts in order.
     */
    fun done(mangaId: Long) {
        val current = run ?: return
        synchronized(current) {
            if (run !== current) return
            current.done(mangaId)?.let { state.value = it }
        }
    }

    /**
     * One update's counts: each view's queued series ([queued]: categories by series id, a series without any in the
     * default category 0; a category in [parents], parent id by child id, counts for its parent too), counted once at
     * the start, and the ones done. [done] costs the views of one series.
     */
    class Run(queued: Map<Long, List<Long>>, parents: Map<Long, Long>) {
        private val viewsOf = HashMap<Long, LongArray>(queued.size)
        private val total = HashMap<Long, Int>()
        private val finished = HashMap<Long, Int>()
        private val doneIds = HashSet<Long>()
        private var current: Map<Long, Float>

        init {
            queued.forEach { (id, categories) ->
                val views = LinkedHashSet<Long>()
                views.add(LibraryViews.ALL_ID)
                categories.ifEmpty { listOf(0L) }.forEach { category ->
                    views.add(category)
                    parents[category]?.let(views::add)
                }
                viewsOf[id] = views.toLongArray()
                views.forEach { total.merge(it, 1, Int::plus) }
            }
            current = total.mapValues { 0f }
        }

        /** Each view's progress, for the views with series still to update. */
        @Synchronized
        fun progress(): Map<Long, Float> = current

        /** Counts [mangaId] done; returns the new progress, or null when nothing changed. */
        @Synchronized
        fun done(mangaId: Long): Map<Long, Float>? {
            val views = viewsOf[mangaId] ?: return null
            if (!doneIds.add(mangaId)) return null
            val next = HashMap(current)
            views.forEach { view ->
                val done = finished.merge(view, 1, Int::plus)!!
                val count = total.getValue(view)
                if (done < count) next[view] = done.toFloat() / count else next.remove(view)
            }
            current = next
            return next
        }
    }
}
