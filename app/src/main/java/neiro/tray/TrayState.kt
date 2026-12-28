package neiro.tray

import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import neiro.look.LookMotion
import neiro.look.withRoom
import kotlin.math.roundToInt

/** One tray in the list, under the row of the item [id]: it shows [content], and is open by [share]. */
@Stable
class Tray<T>(id: Long, content: T, serial: Int, share: Float = 0f) {
    var content by mutableStateOf(content)
        internal set
    var id by mutableLongStateOf(id)
        internal set

    /** From 0, not there, to 1. */
    var share by mutableFloatStateOf(share)
        internal set

    /** With the space after it, in pixels, where it has that in the list from the start. */
    internal var height = 0

    /** How much of its height isn't in sight yet: what is after it is drawn that much further up. */
    internal val unopened: Float get() = height * (1 - share)

    val key = "neiro_tray_$serial"
}

/**
 * Which series lies open in a list, at most one, and the way there. A tray has its whole height in the list from the first
 * frame to the last; what is after it is drawn over that until it is open ([Tray.unopened]), and the list only goes up or
 * down where a row has to make way. With [moves] a tray grows in the list instead, and the row that was tapped is put to
 * its place again with every frame.
 */
@Stable
class TrayState<T>(private val moves: Moves? = null) {

    /** How long it takes to [open] and to [close], in milliseconds, each with [easing]. */
    class Moves(val open: Int, val close: Int, val easing: Easing)

    /** The look's, for trays without [moves]. */
    var motion = LookMotion()

    /** How much higher than its screen the list is laid out while trays move, so what they push off it stays there. */
    internal var room by mutableIntStateOf(0)
        private set
    private var laidOut = 0

    /** Goes on the list, which ends with the item [END] as long as there is [room]. */
    internal val inRoom: Modifier = Modifier.withRoom({ room }) { laidOut = it }

    /** The open one, and any still closing. */
    val trays = mutableStateListOf<Tray<T>>()

    var openId: Long? by mutableStateOf(null)
        private set

    /** Series across. Kept here, as a list that comes back has none until it is measured. */
    var span by mutableIntStateOf(1)
        internal set

    /** Trays are opening or closing: the list's own animation of moved series has to stay out of it. */
    var isMoving = false
        private set

    private var serial = 0
    private var move = 0

    val taps = CoverTaps()

    /** A tap on the cover of the series [id] at [now], in milliseconds. */
    fun tap(id: Long, now: Long): CoverTaps.Tap = taps.tap(id, now, openId)

    /** Takes all trays away at once: another view, or nothing of them in sight. */
    fun clear() {
        move++
        isMoving = false
        openId = null
        trays.clear()
        room = 0
    }

    /** Has the series [id] open as it was, showing [content], with [span] series across. */
    fun restore(id: Long, content: T, span: Int) {
        clear()
        this.span = span
        trays += Tray(id, content, serial++, share = 1f)
        openId = id
    }

    /**
     * Opens the series [id] instead of any other, showing [content]. The [rows] begin with the series [ids]; a tray is
     * [height] tall with the space after it, a guess as long as it isn't laid out. On a screen too low for both, the row
     * may go [above] the list's top; [onAbove] makes way.
     */
    suspend fun open(
        id: Long,
        content: T,
        rows: TrayRows,
        ids: List<Long>,
        height: () -> Int,
        above: Int = 0,
        onAbove: () -> Unit = {},
    ) {
        if (rows.span > 0) span = rows.span
        val index = ids.indexOf(id)
        val after = TrayPlacing.after(index, span, ids.size)
        // Under the same row nothing opens or closes, the tray only changes what it shows
        val same = trays.firstOrNull { TrayPlacing.after(ids.indexOf(it.id), span, ids.size) == after }
        if (same != null) {
            same.id = id
            same.content = content
        } else {
            trays += Tray(id, content, serial++)
        }
        openId = id
        if (moves == null) {
            trays.first { it.id == id }.height = height()
            room = trays.sumOf { it.height }
        }
        val shown = rows.shown
        val row = shown.firstOrNull { it.key == id }
        // Where it is seen
        val top = (row?.top ?: 0) - over(ids, index).roundToInt()
        // Covers in a row can differ in height by their titles
        val rowHeight = shown.filter { it.top == row?.top }.maxOfOrNull { it.bottom - it.top } ?: 0
        val bottom = rows.bottom - laidOut
        val liftNow = {
            if (row == null) 0 else TrayPlacing.lift(top, top + rowHeight, height(), top = -above, bottom = bottom)
        }
        val lift = liftNow()
        if (row != null && lift > 0 && top - lift < 0) onAbove()
        taps.lifted = lift > 0
        move(rows, ids, row?.let { Anchor(index, it.top, liftNow) })
    }

    /** Closes it with what is in sight staying: its row, or the one after it when that has scrolled out. */
    suspend fun close(rows: TrayRows, ids: List<Long>) {
        val index = ids.indexOf(openId ?: return)
        openId = null
        taps.lifted = false
        val shown = rows.shown
        if (index < 0 || trays.none { tray -> shown.any { it.key == tray.key } }) return clear()
        val held = shown.firstOrNull { it.key == ids[index] }
            ?: ids.getOrNull(TrayPlacing.after(index, span, ids.size))?.let { id -> shown.firstOrNull { it.key == id } }
        room = trays.sumOf { it.height }
        move(rows, ids, held?.let { Anchor(ids.indexOf(it.key), it.top) { 0 } })
    }

    /** The series at [index], whose row is at [top] and goes up by [lift]. */
    private class Anchor(val index: Int, val top: Int, val lift: () -> Int)

    /** The trays before the series at [index]. */
    private fun before(ids: List<Long>, index: Int) =
        trays.filter { TrayPlacing.after(ids.indexOf(it.id), span, ids.size) <= index }

    /** How much further down in the list the series at [index] is than it is seen. */
    private fun over(ids: List<Long>, index: Int): Float = before(ids, index).fold(0f) { sum, it -> sum + it.unopened }

    private suspend fun move(rows: TrayRows, ids: List<Long>, anchor: Anchor?) {
        val mine = ++move
        val isOpening = openId != null
        val from = trays.map { it to it.share }
        // His finger is on the list: it is his from there, and the trays just finish
        var held = true
        val way = anchor?.let { Way(rows, ids, it) }

        fun step(progress: Float) {
            if (mine != move) return
            if (rows.isScrolling) held = false
            from.forEach { (tray, share) ->
                val to = if (tray.id == openId) 1f else 0f
                tray.share = share + (to - share) * progress
            }
            if (held) way?.go(progress)
        }
        isMoving = true
        if (moves != null) way?.put(0f)
        try {
            try {
                if (moves == null) {
                    motion.unfold(isOpening, ::step)
                } else {
                    val spec = tween<Float>(if (isOpening) moves.open else moves.close, easing = moves.easing)
                    animate(0f, 1f, animationSpec = spec) { progress, _ -> step(progress) }
                }
            } finally {
                if (mine == move) {
                    val first = rows.shown.firstOrNull()?.key
                    val isFirstGone = trays.any { it.id != openId && it.key == first }
                    trays.forEach { it.share = 1f }
                    trays.removeAll { it.id != openId }
                    room = 0
                    // Else the list keeps its place by itself
                    if (held && (moves != null || isFirstGone)) way?.put(1f)
                }
            }
            // The list closes up over what went, in this frame
            if (moves == null) withFrameNanos {}
        } finally {
            if (mine == move) isMoving = false
        }
    }

    /** The way of the row [anchor] while trays move. */
    private inner class Way(private val rows: TrayRows, private val ids: List<Long>, private val anchor: Anchor) {
        private val seen = anchor.top - over(ids, anchor.index)

        /** Where it is in the list now. */
        private var at = anchor.top.toFloat()

        fun go(progress: Float) {
            if (moves != null) return put(progress)
            at -= rows.scroll(at - (seen - up() * progress + over(ids, anchor.index)))
        }

        /** Its place in the list counts the trays before it, those closing included. */
        fun put(progress: Float) =
            rows.put(anchor.index + before(ids, anchor.index).size, (up() * progress - seen).roundToInt())

        /** As far as its tray needs, or down when without that the list ends over its foot. */
        private fun up(): Float {
            if (openId != null || moves != null) return anchor.lift().toFloat()
            val end = rows.shown.lastOrNull()?.takeIf { it.key == END } ?: return 0f
            val left = end.top - (at - anchor.top) - trays.sumOf { it.height }
            return -(rows.bottom - laidOut - left).coerceAtLeast(0f)
        }
    }

    internal companion object {
        /** The key of a list's last item while trays move, [room] high: what comes up from under its end. */
        const val END = "neiro_tray_end"
    }
}
