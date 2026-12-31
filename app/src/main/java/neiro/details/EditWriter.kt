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
    private val waiting = MutableStateFlow(emptyMap<Long, SeriesEdits>())
    private val due = Channel<Unit>(Channel.CONFLATED)

    init {
        scope.launch(Dispatchers.IO) {
            due.receiveAsFlow().collect { waiting.value.forEach { (id, edits) -> store(id, edits) } }
        }
        @OptIn(FlowPreview::class)
        waiting.debounce(PAUSE).onEach { flush() }.launchIn(scope)
    }

    fun write(mangaId: Long, edits: SeriesEdits) = waiting.update { it + (mangaId to edits) }

    /** Stores what waits now. */
    fun flush() {
        val _ = due.trySend(Unit)
    }

    /** Returns once all that was typed is stored. */
    suspend fun settle() {
        flush()
        val _ = waiting.first { it.isEmpty() }
    }

    private suspend fun store(mangaId: Long, edits: SeriesEdits) {
        try {
            store.change(mangaId) { edits }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Couldn't store the edits of series $mangaId" }
        }
        // Unless more was typed meanwhile
        waiting.update { if (it[mangaId] == edits) it - mangaId else it }
    }

    private companion object {
        val PAUSE = 500.milliseconds
    }
}
