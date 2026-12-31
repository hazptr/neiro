package neiro.details

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import logcat.LogPriority
import mihon.core.metro.AppCoroutineScope
import tachiyomi.core.common.util.system.logcat
import kotlin.time.Duration.Companion.milliseconds

/**
 * Stores what the editor makes of series, off the thread that shows it and also once it is closed. Each time costs the
 * whole library a read, so what is typed waits for a pause, or for [flush].
 */
@Inject
@SingleIn(AppScope::class)
class EditWriter(private val store: SeriesEditStore, @AppCoroutineScope scope: CoroutineScope) {
    private val waiting = MutableStateFlow(emptyMap<Long, Edited>())
    private val due = Channel<Unit>(Channel.CONFLATED)

    /** An editor had the edits [old] of a series and made them what they are [now]. */
    private data class Edited(val old: SeriesEdits, val now: SeriesEdits)

    init {
        scope.launch(Dispatchers.IO) {
            due.receiveAsFlow().collect { waiting.value.forEach { (id, edited) -> store(id, edited) } }
        }
        @OptIn(FlowPreview::class)
        waiting.debounce(PAUSE).onEach { flush() }.launchIn(scope)
    }

    /** An editor made the edits [old] of [mangaId] what they are [now]. */
    fun write(mangaId: Long, old: SeriesEdits, now: SeriesEdits) =
        waiting.update { it + (mangaId to Edited(it[mangaId]?.old ?: old, now)) }

    /** Stores what waits now. */
    fun flush() {
        val _ = due.trySend(Unit)
    }

    /** Returns once all that was typed is stored. */
    suspend fun settle() {
        flush()
        val _ = waiting.first { it.isEmpty() }
    }

    private suspend fun store(mangaId: Long, edited: Edited) {
        try {
            store.change(mangaId) { stored ->
                // One that came late, or from another editor, isn't in this one
                val isBannerKept = edited.now.banner == edited.old.banner
                if (isBannerKept) edited.now.copy(banner = stored.banner) else edited.now
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Couldn't store the edits of series $mangaId" }
        }
        // Unless more was typed meanwhile
        waiting.update { if (it[mangaId] == edited) it - mangaId else it }
    }

    private companion object {
        val PAUSE = 500.milliseconds
    }
}
