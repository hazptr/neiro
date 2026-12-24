package neiro.live

import androidx.compose.runtime.mutableStateMapOf
import eu.kanade.tachiyomi.source.Source
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The [LiveSeries]s behind a pager of series, whatever draws it. Only the series on screen loads its pages. The next one
 * gets its details once that one has its page list, and its own page list and first image once that one has nothing left
 * to load. The ones seen lately keep their place.
 */
class LiveSeriesDeck(private val scope: CoroutineScope, private val loaders: LiveLoaders) {

    private val loaded = mutableStateMapOf<Long, LiveSeries>()

    // Ids in loaded, the one seen last at the end
    private val recent = ArrayDeque<Long>()
    private var nextJob: Job? = null

    fun series(mangaId: Long, source: Source): LiveSeries =
        loaded[mangaId] ?: LiveSeries(mangaId, source, loaders).also {
            loaded[mangaId] = it
            recent.addLast(mangaId)
        }

    /** [current] is on screen: load it, then the start of [next], and stop everything else. */
    fun show(current: Pair<Long, Source>, next: Pair<Long, Source>?) {
        val (id, source) = current
        if (loaded[id]?.stale == true) {
            loaded.remove(id)
            recent.remove(id)
        }
        val series = series(id, source)
        recent.remove(id)
        recent.addLast(id)
        nextJob?.cancel()
        loaded.forEach { (other, it) ->
            when (other) {
                id -> Unit
                next?.first -> it.rest()
                else -> it.stop()
            }
        }
        while (recent.size > KEPT) loaded.remove(recent.removeFirst())
        series.start(scope)
        if (next == null) return
        nextJob = scope.launch {
            series.state.first { it != LiveSeries.State.Loading }
            val following = series(next.first, next.second)
            val _ = following.prepare(scope)
            series.awaitLoaded()
            following.startEarly(scope)
        }
    }

    /** The reader takes over: it moves the place he stopped at, so the series starts over when he's back. */
    fun onReading(series: LiveSeries) {
        series.stale = true
        stop()
    }

    fun stop() {
        nextJob?.cancel()
        loaded.values.forEach { it.stop() }
    }
}

private const val KEPT = 12
