package neiro.pill

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import mihon.core.navigation.Navigator

/** A line for the result pill; [action]: a button at its end ([label]) that runs [onClick], which the pill then hides. */
class PillMessage(val text: String, val action: Action? = null) {
    class Action(val label: String, val onClick: (Navigator) -> Unit)
}

/** What file work does with downloads. */
enum class MoveKind { MOVE, COPY, MATCH, DELETE }

/**
 * How far a migration's, a match's or a delete's file work is: [done] of [total] downloads, and the bytes freed so far
 * by a delete, -1 when not known (shown once above 0).
 */
data class MoveProgress(val done: Int, val total: Int, val kind: MoveKind, val bytes: Long = -1)

/**
 * How work on files ends, a line each, and the progress of the one running, for the pill over whatever screen is open
 * ([ResultPill]).
 */
@Inject
@SingleIn(AppScope::class)
class PillMessages {

    /** The lines, in order; the pill takes them one at a time. */
    val messages = Channel<PillMessage>(Channel.BUFFERED)

    /** The line the pill was showing when its screen went away; shown again, in full, by the next one. */
    @Volatile
    internal var interrupted: PillMessage? = null

    private val _progress = MutableStateFlow<MoveProgress?>(null)

    /** The running file work (a migration's, a match's, a delete's), null when none runs. */
    val progress: StateFlow<MoveProgress?> = _progress.asStateFlow()

    internal fun progress(value: MoveProgress?) {
        _progress.value = value
    }
}
