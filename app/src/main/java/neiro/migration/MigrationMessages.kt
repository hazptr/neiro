package neiro.migration

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import mihon.core.navigation.Navigator
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** A line for the result pill; [action]: a button at its end ([label]) that runs [onClick], which the pill then hides. */
class MigrationMessage(val text: String, val action: Action? = null) {
    class Action(val label: String, val onClick: (Navigator) -> Unit)
}

/** What the file work does with downloads. */
enum class MoveKind { MOVE, COPY, MATCH, DELETE }

/**
 * How far a migration's, a match's or a delete's file work is: [done] of [total] downloads, and the bytes freed so far
 * by a delete, -1 when not known (shown once above 0).
 */
data class MoveProgress(val done: Int, val total: Int, val kind: MoveKind, val bytes: Long = -1)

/**
 * The result lines migrations and matches end with, and the progress of the one running, shown by [MigrationHost]'s
 * pill.
 */
@Inject
@SingleIn(AppScope::class)
class MigrationMessages {

    /** The lines migrations end with, in order; the pill takes them one at a time. */
    val messages = Channel<MigrationMessage>(Channel.BUFFERED)

    /** The line the pill was showing when its screen went away; shown again, in full, by the next one. */
    @Volatile
    internal var interrupted: MigrationMessage? = null

    private val _progress = MutableStateFlow<MoveProgress?>(null)

    /** The running file work (a migration's, a match's, a delete's), null when none runs. */
    val progress: StateFlow<MoveProgress?> = _progress.asStateFlow()

    internal fun progress(value: MoveProgress?) {
        _progress.value = value
    }
}

/** Marks a bulk migration run in its coroutine context: what the run did with the downloads, said once when it ends. */
class MigrationRun : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<MigrationRun>

    internal val summary = DownloadsAnnouncer.Summary()
}
