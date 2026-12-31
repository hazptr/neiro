package neiro.track

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Which rows of Check the user had the time to look at: only those are settled by its button. One that comes in while he
 * is about to tap waits for the next tap, and so does the next screenful.
 */
@Stable
internal class CheckSight(private val clock: TimeSource = TimeSource.Monotonic) {
    private var since = emptyMap<Long, TimeMark>()
    private var moved: TimeMark? = null
    private var seen by mutableStateOf(emptySet<Long>())
    private var pressed by mutableStateOf<Set<Long>?>(null)

    /** Those on the screen, in their order. */
    var rows by mutableStateOf(emptyList<TrackItem.Row>())
        private set

    /** What the button settles, by their series: it stays the same under a finger. */
    val ready: Set<Long> get() = pressed ?: seen

    val isPressed: Boolean get() = pressed != null

    /** The rows only just gave way to others: a tap on one was meant for what stood there before. */
    val isJustMoved: Boolean get() = moved?.let { it.elapsedNow() < BEFORE_A_TAP } == true

    fun show(rows: List<TrackItem.Row>) {
        val before = since.keys.toList()
        val ids = rows.map { it.series.id }
        if (ids.take(before.size) != before) moved = clock.markNow()
        since = ids.associateWith { since[it] ?: clock.markNow() }
        seen = seen.filterTo(LinkedHashSet()) { it in since }
        this.rows = rows
    }

    /** Takes in those that were there for long enough by now. Returns when to do so again, null once that is all. */
    fun look(): Duration? {
        val left = since.mapValues { LOOK - it.value.elapsedNow() }
        seen = left.filterValues { !it.isPositive() }.keys
        return left.values.filter { it.isPositive() }.minOrNull()
    }

    /** What a tap settles now: not what only just got [ready], unless that is all. */
    fun forTap(): Set<Long> =
        seen.filterTo(LinkedHashSet()) { since.getValue(it).elapsedNow() >= LOOK + BEFORE_A_TAP }.ifEmpty { seen }

    /** A finger is on the button from now on, or no more. */
    fun press(isDown: Boolean) {
        pressed = if (isDown) forTap() else null
    }

    private companion object {
        /** Two covers and a title are compared no faster. */
        val LOOK = 1.seconds
    }
}
