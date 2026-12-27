package neiro.tray

import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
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
import kotlin.math.roundToInt

/** One tray in the list, under the row of the item [id]: it shows [content], and is open by [share]. */
@Stable
class Tray<T>(id: Long, content: T, serial: Int, share: Float = 0f) {
    var content by mutableStateOf(content)
        internal set
    var id by mutableLongStateOf(id)
        internal set

    /** From 0, not there, to 1. Read while measuring: the rows after it follow. */
    var share by mutableFloatStateOf(share)
        internal set

    val key = "neiro_tray_$serial"
}

/**
 * Which series lies open in a list, at most one, and the way there, which takes [moves]. While trays open and close the row that was
 * tapped is put to its place again with every frame, whatever changes size above it; everything else follows from the
 * list's own layout, so no place in it is ever empty.
 */
@Stable
class TrayState<T>(private val moves: Moves = Moves()) {

    /** How long it takes to [open] and to [close], in milliseconds, each with [easing]. */
    class Moves(val open: Int = MOVE_MS, val close: Int = MOVE_MS, val easing: Easing = FastOutSlowInEasing)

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
        val shown = rows.shown
        val row = shown.firstOrNull { it.key == id }
        // Covers in a row can differ in height by their titles
        val rowBottom = shown.filter { it.top == row?.top }.maxOfOrNull { it.bottom } ?: 0
        val bottom = rows.bottom
        val liftNow = {
            if (row ==
                null
            ) {
                0
            } else {
                TrayPlacing.lift(row.top, rowBottom, height(), top = -above, bottom = bottom)
            }
        }
        val lift = liftNow()
        if (row != null && lift > 0 && row.top - lift < 0) onAbove()
        taps.lifted = lift > 0
        move(rows, ids, row?.let { Anchor(index, it.top, liftNow) }, moves.open)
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
        move(rows, ids, held?.let { Anchor(ids.indexOf(it.key), it.top) { 0 } }, moves.close)
    }

    /** The series at [index], whose row is at [top] and goes up by [lift]. */
    private class Anchor(val index: Int, val top: Int, val lift: () -> Int)

    private suspend fun move(rows: TrayRows, ids: List<Long>, anchor: Anchor?, duration: Int) {
        val mine = ++move
        val from = trays.map { it to it.share }

        // Its place in the list counts the trays before it, those closing included
        fun hold(progress: Float) {
            anchor ?: return
            val above = trays.count { TrayPlacing.after(ids.indexOf(it.id), span, ids.size) <= anchor.index }
            rows.put(anchor.index + above, (anchor.lift() * progress).roundToInt() - anchor.top)
        }
        isMoving = true
        // His finger is on the list: it is his from there, and the trays just finish
        var held = true
        hold(0f)
        try {
            animate(0f, 1f, animationSpec = tween(duration, easing = moves.easing)) { progress, _ ->
                if (mine != move) return@animate
                if (rows.isScrolling) held = false
                from.forEach { (tray, share) ->
                    val to = if (tray.id == openId) 1f else 0f
                    tray.share = share + (to - share) * progress
                }
                if (held) hold(progress)
            }
        } finally {
            if (mine == move) {
                trays.forEach { it.share = 1f }
                trays.removeAll { it.id != openId }
                if (held) hold(1f)
                isMoving = false
            }
        }
    }

    companion object {
        const val MOVE_MS = 220
    }
}
