package neiro.look

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastFirstOrNull
import androidx.compose.ui.util.lerp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

// What unfolds inside a page. It has its whole room from the first frame on, so nothing is measured on the way: it is
// uncovered from its top down, and what is under it is drawn further up until it is open

/** Goes on what opens under a cover, [gap] before what is after it: as much of it is in sight as [share] says. */
@Composable
internal fun Modifier.uncovered(gap: Dp, share: () -> Float): Modifier {
    val look = appLook
    return drawWithContent {
        val open = share()
        if (open >= 1f) return@drawWithContent drawContent()
        between(-look.trayReach.toPx(), size.height * open, look.run { unfoldLean(open) }) {
            this@drawWithContent.drawContent()
        }
    }.padding(bottom = gap)
}

/** Draws [content] from [top] to [foot], which is [lean] higher at its end. */
private fun DrawScope.between(top: Float, foot: Float, lean: Float, content: DrawScope.() -> Unit) {
    if (foot <= top) return
    if (lean <= 0f) return clipRect(0f, top, size.width, foot, block = content)
    val high = (foot - lean).coerceAtLeast(top)
    val isLtr = layoutDirection == LayoutDirection.Ltr
    val path = Path().apply {
        moveTo(0f, top)
        lineTo(size.width, top)
        lineTo(size.width, if (isLtr) high else foot)
        lineTo(0f, if (isLtr) foot else high)
        close()
    }
    clipPath(path, block = content)
}

/**
 * Goes on a list: it is laid out as if its screen went on for [room] pixels, so what is pushed off it stays built.
 * [room] is asked again after measuring, for what isn't known before. [onLaidOut] gets what there is of it.
 */
internal fun Modifier.withRoom(room: () -> Int, onLaidOut: (Int) -> Unit): Modifier =
    layout { measurable, constraints ->
        var more = room()
        var list = measurable.measure(constraints.higher(more))
        repeat(3) {
            val now = room()
            if (now <= more) return@repeat
            more = now
            list = measurable.measure(constraints.higher(more))
        }
        onLaidOut(more)
        layout(list.width, list.height - more) { list.place(0, 0) }
    }

private fun Constraints.higher(by: Int) =
    if (by == 0 || !hasBoundedHeight) this else copy(minHeight = minHeight + by, maxHeight = maxHeight + by)

/**
 * The parts of a page on their way open or shut: among the rows of its list that are [UnfoldingRows], or over them. The
 * page [scrolls]; it has no [layout] where it is laid out whole.
 */
@Stable
internal class ListUnfolds(
    private val scrolls: () -> ScrollableState? = { null },
    private val layout: () -> LazyListLayoutInfo?,
) {

    abstract class Part(share: Float) {
        /** How much of it is in sight, 0 to 1. */
        var share by mutableFloatStateOf(share)

        /** How high it is, as far as that is known. */
        abstract fun height(list: ListUnfolds): Int

        /** Whether it is over the row at [index]; [LEAD] is what comes before the rows. */
        abstract fun isOver(index: Int): Boolean

        /** Where the row at [index] begins in it, in pixels; null for one that isn't in it. */
        open fun startOf(index: Int, list: ListUnfolds): Int? = null

        /** How far it still goes on under the screen's foot when it is open, for one that is to be seen whole. */
        open fun over(): Float = 0f

        internal var job: Job? = null
        internal var onEnd: () -> Unit = {}
        internal var isOpening = false

        /** How far the page has gone up for what is [over]. */
        internal var raised = 0f
    }

    val parts = mutableStateListOf<Part>()

    val isMoving: Boolean get() = parts.isNotEmpty()

    val info: LazyListLayoutInfo? get() = layout()

    /** How much higher than its screen the list is laid out. */
    var room = 0
        private set

    private class Setting(val scope: CoroutineScope, val motion: LookMotion)

    private var setting: Setting? = null

    /** No row is lower than this, in pixels; 0 while there is no list. */
    var leastRow = 0f
        private set

    /** The page is there, and no row in it is lower than [leastRow]. */
    fun begin(scope: CoroutineScope, motion: LookMotion, leastRow: Float) {
        this.leastRow = leastRow
        setting = Setting(scope, motion)
    }

    /** Opens or shuts [part] from where it is, and says so [onEnd]; [at once][isAtOnce] also while there is no page. */
    fun move(part: Part, isOpening: Boolean, isAtOnce: Boolean = false, onEnd: () -> Unit = {}) {
        part.job?.cancel()
        part.raised = 0f
        part.isOpening = isOpening
        part.onEnd = onEnd
        val (scope, motion) = setting?.takeUnless { isAtOnce }?.let { it.scope to it.motion } ?: return end(part)
        if (part !in parts) parts += part
        val from = part.share
        val to = if (isOpening) 1f else 0f
        part.job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            motion.unfold(isOpening) { done ->
                part.share = lerp(from, to, done)
                if (isOpening) raise(part, done)
            }
            end(part)
        }
    }

    /** Has the page go up at once for what is [over][Part.over] of [part], open from the start. */
    fun raise(part: Part) = raise(part, done = 1f)

    private fun raise(part: Part, done: Float) {
        val page = scrolls() ?: return
        val to = (part.over() + part.raised) * done
        // From there it is the finger's
        if (to <= part.raised || page.isScrollInProgress) return
        part.raised += page.dispatchRawDelta(to - part.raised)
    }

    /** Has those [which] are on their way where they go. */
    fun settle(which: (Part) -> Boolean = { true }) = parts.filter(which).forEach {
        it.job?.cancel()
        end(it)
    }

    private fun end(part: Part) {
        parts -= part
        part.share = if (part.isOpening) 1f else 0f
        part.onEnd()
    }

    /**
     * Whether what comes after a part that begins at [top] still fills the screen without it: the rows at [after]. Else
     * the list would come down as it shuts, unless it is at its top.
     */
    fun reaches(top: Int, after: IntRange): Boolean {
        val info = info ?: return false
        if (info.visibleItemsInfo.firstOrNull()?.let { it.index == 0 && it.offset == 0 } == true) return true
        val seen = info.visibleItemsInfo.associateBy { it.index }
        var foot = top.toFloat()
        val end = info.viewportEndOffset - info.afterContentPadding - room
        return foot >= end || after.any { index ->
            foot += seen[index]?.size?.toFloat() ?: leastRow
            foot >= end
        }
    }

    /** How far up what follows [part] is drawn. */
    fun up(part: Part): Float = (1 - part.share) * part.height(this)

    /** How far up the row at [index] is drawn, by default what follows all of them. */
    fun up(index: Int = Int.MAX_VALUE): Float =
        parts.sumOf { if (it.isOver(index)) up(it).toDouble() else 0.0 }.toFloat()

    private val on: Modifier = Modifier
        // It is laid out higher than its screen
        .drawWithContent { if (isMoving) clipRect { this@drawWithContent.drawContent() } else drawContent() }
        .withRoom({ roomNow() }) { room = it }

    private fun roomNow(): Int =
        if (!isMoving || info == null) 0 else Snapshot.withoutReadObservation { parts.sumOf { it.height(this) } }

    /** Goes on the list. */
    @Composable
    fun modifier(): Modifier {
        val scope = rememberCoroutineScope()
        val motion = lookMotion
        val least = with(LocalDensity.current) { 48.dp.toPx() }
        DisposableEffect(this, scope, motion, least) {
            begin(scope, motion, least)
            onDispose {
                setting = null
                settle()
            }
        }
        return on
    }

    /** Goes on the row at [index]: it goes up over the parts it is under, and is uncovered in the one it is in. */
    @Composable
    fun row(index: Int): Modifier {
        if (!isMoving) return Modifier
        val look = appLook
        return Modifier
            .graphicsLayer { translationY = -up(index) }
            .drawWithContent {
                val part = parts.firstOrNull { it.startOf(index, this@ListUnfolds) != null }
                val start = part?.startOf(index, this@ListUnfolds)
                if (part == null || start == null) return@drawWithContent drawContent()
                val foot = part.height(this@ListUnfolds) * part.share - start
                between(-size.height, foot, look.run { unfoldLean(part.share) }) {
                    this@drawWithContent.drawContent()
                }
            }
    }

    /** Goes on what follows in the row that has [part]. */
    fun under(part: Part?): Modifier =
        if (part == null) Modifier else Modifier.graphicsLayer { translationY = -up(part) }

    /** Goes on what is before the rows, but after what unfolds over them. */
    val lead: Modifier get() = if (isMoving) Modifier.graphicsLayer { translationY = -up(LEAD) } else Modifier

    /** Goes on what is after the rows. */
    val tail: Modifier get() = if (isMoving) Modifier.graphicsLayer { translationY = -up() } else Modifier

    /** Last in the list: what would come up over its end as it is laid out higher. */
    fun end(list: LazyListScope) {
        if (!isMoving) return
        list.item(key = ROOM, contentType = ROOM) {
            Spacer(
                Modifier.fillMaxWidth().layout { measurable, constraints ->
                    // As high as anything that shuts can be
                    val all = Snapshot.withoutReadObservation { info?.viewportSize?.height ?: 0 } * 2
                    val placeable = measurable.measure(constraints.copy(minHeight = all, maxHeight = all))
                    layout(placeable.width, all) { placeable.place(0, 0) }
                },
            )
        }
    }

    companion object {
        const val LEAD = -1
        private const val ROOM = "neiro-room"
    }
}

/**
 * [list], whose rows from here on move while something [unfolds] among them. Each by a layer of its own: a list that is
 * drawn a second time in one frame has no pictures the first time on Android 11.
 */
internal class UnfoldingRows(private val list: LazyListScope, private val unfolds: ListUnfolds) :
    LazyListScope by list {
    private var count = 0

    override fun item(key: Any?, contentType: Any?, content: @Composable LazyItemScope.() -> Unit) {
        val unfolds = unfolds
        val index = count++
        list.item(key, contentType) { MovingRow(unfolds, index) { content() } }
    }

    override fun items(
        count: Int,
        key: ((index: Int) -> Any)?,
        contentType: (index: Int) -> Any?,
        itemContent: @Composable LazyItemScope.(index: Int) -> Unit,
    ) {
        val unfolds = unfolds
        val first = this.count
        this.count += count
        list.items(count, key, contentType) { index -> MovingRow(unfolds, first + index) { itemContent(index) } }
    }
}

@Composable
private fun MovingRow(unfolds: ListUnfolds, index: Int, content: @Composable () -> Unit) =
    Column(unfolds.row(index)) { content() }

/**
 * Says how many of [rows] that open are to be built by now, a few more in each frame from the top down: a slow phone
 * can't build a whole screen of them in one.
 */
internal suspend fun buildInPieces(rows: Int, onBuilt: (Int) -> Unit) {
    var built = 0
    eachFrame {
        built += 2
        onBuilt(built)
        built < rows
    }
}

/** Something over the page's rows that comes and goes while that is read; it [isThere] from the start, or not. */
@Stable
internal class UnfoldSlot(isThere: Boolean) {
    private val place = UnfoldPlace()
    private var isOpen = isThere

    /** While it is on its way there or gone. */
    var part: ListUnfolds.Part? by mutableStateOf(null)
        private set

    /** Whether it is in the page: until it is shut. */
    var isListed by mutableStateOf(isThere)
        private set

    /** Has it come or go; [move] is [ListUnfolds.move], or decides whether that would be seen. */
    fun show(isThere: Boolean, move: (part: ListUnfolds.Part, isOpening: Boolean, onEnd: () -> Unit) -> Unit) {
        if (isThere == isOpen) return
        isOpen = isThere
        isListed = true
        val moved = part ?: SlotPart(if (isThere) 0f else 1f).also { part = it }
        move(moved, isThere) {
            part = null
            isListed = isOpen
        }
    }

    /** Goes on it. */
    @Composable
    fun modifier(): Modifier {
        val part = part ?: return place.on
        return place.on.uncovered(0.dp) { part.share }
    }

    private inner class SlotPart(share: Float) : ListUnfolds.Part(share) {
        override fun height(list: ListUnfolds) = place.height
        override fun isOver(index: Int) = true
    }
}

/** How high something is in a page that may unfold there. */
internal class UnfoldPlace {
    var height = 0
        private set

    val on: Modifier = Modifier.onSizeChanged { height = it.height }
}

internal fun LazyListLayoutInfo.itemOf(key: Any) = visibleItemsInfo.fastFirstOrNull { it.key == key }
