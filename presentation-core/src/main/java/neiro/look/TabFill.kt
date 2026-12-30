package neiro.look

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.DisposableEffectResult
import androidx.compose.runtime.DisposableEffectScope
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos

/**
 * A tab opened over another, which is still seen until all of this one [isWhole]: it is built after the frame of the tap,
 * its list from the top down ([ListFill]). One that [isIn] already is built at once.
 */
@Stable
class TabFill(isIn: Boolean) {
    var isBuilt by mutableStateOf(isIn)
        private set
    private var isLaidOut = isIn

    /** The tab's first list, until it has come: later ones are built at once. */
    private var next: ListFill? = if (isIn) null else ListFill()
    private var list: ListFill? = null

    /** How much of it still loads. */
    internal var loading = 0

    /** Asked in every frame, not observed. */
    val isWhole: Boolean get() = isLaidOut && loading == 0 && list?.isWhole != false

    internal fun takeList(): ListFill? = next?.also {
        list = it
        next = null
    }

    /** Takes it off again, to be built anew. */
    fun drop() {
        isBuilt = false
        isLaidOut = false
        next = ListFill()
        list = null
    }

    suspend fun run() {
        if (!isBuilt) {
            withFrameNanos {}
            isBuilt = true
        }
        if (isLaidOut) return
        // Only then is it known what it has
        withFrameNanos {}
        isLaidOut = true
    }
}

/** While this is there and [isOn], the tab it is on isn't whole. */
@Composable
fun KeepsLastTab(isOn: Boolean = true) {
    val fill = LocalTabFill.current ?: return
    if (!isOn) return
    DisposableEffect(fill) {
        fill.loading++
        onDispose { fill.loading-- }
    }
}

/** Whether anything of the tab this is on is in sight. */
val LocalTabSeen = compositionLocalOf { true }

/** A [DisposableEffect] of a tab on what is outside it, for as long as the tab is in sight. */
@Composable
fun TabSeenEffect(vararg keys: Any?, effect: DisposableEffectScope.() -> DisposableEffectResult) {
    if (LocalTabSeen.current) DisposableEffect(*keys, effect = effect)
}

/** That of the tab this is on. */
val LocalTabFill = compositionLocalOf<TabFill?> { null }

/**
 * The first rows of a tab's list. A lazy list builds as many as fit its height, all in one frame; this gives it its
 * height in steps, as much in each frame as the device has time for. Its place stays as it is.
 */
@Stable
class ListFill {
    /** How high it may be, 0 for not built yet, [WHOLE] for all its room. */
    private var shown by mutableIntStateOf(0)

    internal val isWhole: Boolean get() = shown == WHOLE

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

    internal suspend fun run() {
        // What is over the list is drawn first
        while (room == 0) withFrameNanos {}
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
