package neiro.tray

import android.content.Context
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import neiro.live.LiveSeries
import neiro.network.Connection
import kotlin.time.Duration.Companion.milliseconds

/** The details and chapters of a series only a list told of, asked for once its tray stays open. */
@Stable
class TrayDetails internal constructor(
    private val series: suspend () -> LiveSeries,
    private val context: Context,
    within: CoroutineScope,
) {
    sealed interface State {
        data object Asking : State

        /** All its source has is stored. */
        data object There : State
        data class Failed(val offline: Boolean) : State
    }

    var state: State by mutableStateOf(State.Asking)
        private set

    private val scope = CoroutineScope(within.coroutineContext + SupervisorJob(within.coroutineContext.job))
    private var job: Job? = null
    private var asked: LiveSeries? = null

    init {
        ask(ASK_AFTER)
    }

    /** Asks again, unless it was closed. */
    fun load() {
        if (scope.isActive) ask(0.milliseconds)
    }

    private fun ask(wait: kotlin.time.Duration) {
        job?.cancel()
        state = State.Asking
        job = scope.launch {
            // Going through series asks no source
            delay(wait)
            val series = asked ?: series().also { asked = it }
            val connection = Connection(context)
            state = if (series.prepare(this).await().isSuccess) {
                State.There
            } else {
                State.Failed(offline = connection.isLost())
            }
        }
    }

    internal fun stop() {
        scope.cancel()
        asked?.stop()
    }

    private companion object {
        val ASK_AFTER = 300.milliseconds
    }
}
