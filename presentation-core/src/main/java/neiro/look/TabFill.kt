package neiro.look

import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * A tab opened over another: its ground is there in the next frame, what stands on it is built after that and fades in,
 * its list from the top down ([ListFill]). One that [isIn] already is built at once.
 */
@Stable
class TabFill(isIn: Boolean) {
    var isBuilt by mutableStateOf(isIn)
        private set

    private val fade = FadeIn(isIn)
    val modifier: Modifier get() = fade.modifier

    /** The tab's first list, until it has come: later ones are built at once. */
    private var list: ListFill? = if (isIn) null else ListFill()

    internal fun takeList(): ListFill? = list.also { list = null }

    suspend fun run(isStill: Boolean) {
        if (isBuilt) return
        // The ground is drawn in this frame
        withFrameNanos {}
        isBuilt = true
        fade.run(isStill)
    }
}

/** That of the tab this is on. */
val LocalTabFill = compositionLocalOf<TabFill?> { null }

/**
 * The first rows of a tab's list. A lazy list builds as many as fit its height, all in one frame; this gives it its
 * height in steps, as much in each frame as the device has time for. Its place stays as it is.
 */
@Stable
class ListFill {
    private val fade = FadeIn(isIn = false)
    internal val modifier: Modifier get() = fade.modifier

    /** How high it may be, 0 for not built yet, [WHOLE] for all its room. */
    private var shown by mutableIntStateOf(0)

    // Noted while it is measured, for the frame after
    private var room = 0
    private var measured = 0
    private var slowest = 0f

    /** The height for the list in [room], null while it isn't to be measured at all. */
    internal fun height(room: Int): Int? {
        this.room = room
        return shown.takeIf { it > 0 }?.coerceAtMost(room)
    }

    /** Notes that the list took [nanos] at the last [height]. */
    internal fun took(nanos: Long) {
        val more = shown.coerceAtMost(room) - measured
        if (more <= 0) return
        measured += more
        slowest = maxOf(slowest, nanos / more.toFloat())
    }

    internal suspend fun run(isStill: Boolean): Unit = coroutineScope {
        // What is over the list is drawn first
        while (room == 0) withFrameNanos {}
        launch { fade.run(isStill) }
        while (shown != WHOLE) {
            withFrameNanos { shown = next(measured, slowest, room) }
        }
    }

    companion object {
        const val WHOLE = Int.MAX_VALUE

        /** Leaves some of a frame of 60 in a second. */
        private const val BUDGET_NANOS = 12_000_000f

        /** The list's room is given in so many steps at most: each is a frame, which a slow device takes long for. */
        private const val MOST_STEPS = 4

        /** The height after [measured] of the [room]; [slowest] is the most nanoseconds a pixel of it took so far. */
        fun next(measured: Int, slowest: Float, room: Int): Int {
            val least = (room / MOST_STEPS).coerceAtLeast(1)
            if (measured == 0) return least
            // A step without a new row costs next to nothing, which says nothing of the row after it
            val fits = if (slowest == 0f) room.toFloat() else BUDGET_NANOS / slowest
            val next = measured + fits.coerceAtMost(room.toFloat()).toInt().coerceAtLeast(least)
            return if (next >= room) WHOLE else next
        }
    }
}

/** The frame that builds what fades in may take long: nothing of the fade is skipped for it. */
private class FadeIn(isIn: Boolean) {
    private var seen by mutableFloatStateOf(if (isIn) 1f else 0f)
    val modifier: Modifier = Modifier.graphicsLayer { alpha = seen }

    suspend fun run(isStill: Boolean) {
        if (isStill) seen = 1f
        var last = 0L
        while (seen < 1f) {
            withFrameNanos { now ->
                val millis = if (last == 0L) FRAME_MS else ((now - last) / 1e6f).coerceAtMost(FRAME_MS * 2)
                seen = (seen + millis / WHOLE_MS).coerceAtMost(1f)
                last = now
            }
        }
    }

    private companion object {
        const val WHOLE_MS = 70f
        const val FRAME_MS = 1000 / 60f
    }
}
