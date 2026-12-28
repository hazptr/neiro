package neiro.look

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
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
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastFirstOrNull
import androidx.compose.ui.util.fastForEach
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
internal fun Modifier.withRoom(
    room: () -> Int,
    onLaidOut: (Int) -> Unit,
): Modifier = layout { measurable, constraints ->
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

/** The parts of the page's [list] on their way open or shut. */
@Stable
internal open class ListUnfolds(private val list: () -> LazyListState?) {

    abstract class Part(share: Float) {
        /** How much of it is in sight, 0 to 1. */
        var share by mutableFloatStateOf(share)

        /** How high it is, as far as that is known. */
        abstract fun height(list: ListUnfolds): Int

        /** Where it begins, in pixels from the list's upper edge; null when it isn't there. */
        abstract fun top(list: ListUnfolds): Float?

        var job: Job? = null
        var onEnd: () -> Unit = {}

        /** How far the page has come down for it: without it the list ends over the screen's foot. */
        var down = 0f

        /** How far it still goes on under the screen's foot when it is open, for one that is to be seen whole. */
        open fun over(): Float = 0f

        /** How far the page has gone up for that. */
        internal var raised = 0f
    }

    val parts = mutableStateListOf<Part>()

    val isMoving: Boolean get() = parts.isNotEmpty()

    val info: LazyListLayoutInfo? get() = list()?.layoutInfo

    protected open val scrolls: ScrollableState? get() = list()

    /** How much higher than its screen the list is laid out. */
    var room = 0
        private set
    var place: LayoutCoordinates? = null
        private set

    private class Setting(val scope: CoroutineScope, val motion: LookMotion, val look: AppLookParts)

    private var setting: Setting? = null

    /** No row is lower than this, in pixels; 0 while there is no list. */
    var leastRow = 0f
        private set

    /** What is seen of the list, from the first part's end on, is somewhere else in it. */
    private var movedFrom = Float.POSITIVE_INFINITY

    /** Opens or shuts [part] from where it is, and says so [onEnd]; at once while there is no list. */
    fun move(part: Part, isOpening: Boolean, onEnd: () -> Unit = {}) {
        part.job?.cancel()
        part.raised = 0f
        part.onEnd = onEnd
        val (scope, motion) = setting?.let { it.scope to it.motion } ?: return end(part)
        if (part !in parts) parts += part
        val from = part.share
        val down = part.down
        part.job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            motion.unfold(isOpening) { done ->
                part.share = lerp(from, if (isOpening) 1f else 0f, done)
                lower(part, lerp(down, if (isOpening) 0f else lack(part) ?: down, done))
                if (isOpening) raise(part, done)
            }
            end(part)
        }
    }

    /** Has all of them where they go. */
    fun settle() = parts.toList().forEach {
        it.job?.cancel()
        end(it)
    }

    private fun end(part: Part) {
        parts -= part
        part.onEnd()
    }

    /** How much the list is too short for its screen without [part]; null where its end is far away. */
    protected open fun lack(part: Part): Float? {
        val info = info ?: return null
        val end = info.visibleItemsInfo.lastOrNull()?.takeIf { it.key == ROOM } ?: return null
        val foot = info.viewportEndOffset - info.afterContentPadding - room
        return (foot - (end.offset - part.down - part.height(this))).coerceAtLeast(0f)
    }

    private fun lower(part: Part, to: Float) {
        val list = scrolls ?: return
        // From there it is the finger's
        if (to == part.down || list.isScrollInProgress) return
        part.down -= list.dispatchRawDelta(part.down - to)
    }

    private fun raise(part: Part, done: Float) {
        val list = scrolls ?: return
        val to = (part.over() + part.raised) * done
        if (to <= part.raised || list.isScrollInProgress) return
        part.raised += list.dispatchRawDelta(to - part.raised)
    }

    /** How far up what follows all of them is drawn. */
    fun up(): Float = parts.sumOf { ((1 - it.share) * it.height(this)).toDouble() }.toFloat()

    private val on: Modifier = Modifier
        .onPlaced { place = it }
        // What moves isn't pressed where it was, or what will be there; a drag from it still scrolls
        .pointerInput(this) {
            awaitPointerEventScope {
                while (true) {
                    val changes = awaitPointerEvent(PointerEventPass.Initial).changes
                    if (isMoving) {
                        changes.fastForEach {
                            if (it.changedToDown() &&
                                it.position.y > movedFrom
                            ) {
                                it.consume()
                            }
                        }
                    }
                }
            }
        }
        .drawWithContent {
            val look = setting?.look
            if (!isMoving || look == null) return@drawWithContent drawContent()
            val gaps = parts.mapNotNull { part ->
                part.top(this@ListUnfolds)?.let { Gap(it, part.height(this@ListUnfolds).toFloat(), part.share) }
            }
            val bands = bandsOf(gaps, size.height)
            movedFrom = bands.first().foot
            bands.fastForEach { band ->
                between(band.top, band.foot, look.run { unfoldLean(band.share) }) {
                    translate(top = -band.up) { this@drawWithContent.drawContent() }
                }
            }
        }
        .withRoom({ roomNow() }) { room = it }

    protected open fun roomNow(): Int =
        if (!isMoving) 0 else Snapshot.withoutReadObservation { parts.sumOf { it.height(this) } }

    /** Goes on the list. */
    @Composable
    fun modifier(): Modifier {
        val scope = rememberCoroutineScope()
        val motion = lookMotion
        val look = appLook
        val least = with(LocalDensity.current) { 48.dp.toPx() }
        DisposableEffect(this, scope, motion, look, least) {
            leastRow = least
            setting = Setting(scope, motion, look)
            onDispose {
                setting = null
                settle()
            }
        }
        return on
    }

    /** Last in the list: what would come up over its end as it is laid out higher. */
    fun end(list: LazyListScope) {
        if (!isMoving) return
        list.item(key = ROOM, contentType = ROOM) {
            Spacer(
                Modifier.fillMaxWidth().layout { measurable, constraints ->
                    // As high as anything that shuts can be
                    val all = (place?.size?.height ?: 0) * 2
                    val placeable = measurable.measure(constraints.copy(minHeight = all, maxHeight = all))
                    layout(placeable.width, all) { placeable.place(0, 0) }
                },
            )
        }
    }

    private companion object {
        const val ROOM = "neiro-room"
    }
}

/** [ListUnfolds] for a page that is laid out whole and scrolls in [pane]. */
@Stable
internal class PaneUnfolds(private val pane: () -> ScrollState?) : ListUnfolds({ null }) {
    override val scrolls: ScrollableState? get() = pane()

    override fun lack(part: Part): Float? {
        val pane = pane() ?: return null
        return (pane.value + part.down - (pane.maxValue - part.height(this))).coerceAtLeast(0f)
    }

    override fun roomNow(): Int = 0
}

/** What is at [place] in the page, on its way there or gone. */
internal open class PlacePart(private val place: UnfoldPlace, share: Float) : ListUnfolds.Part(share) {
    override fun height(list: ListUnfolds) = place.height

    override fun top(list: ListUnfolds) = list.place?.let(place::topIn)
}

/** Something in the page that comes and goes while that is read; it [isThere] from the start, or not. */
@Stable
internal class UnfoldSlot(isThere: Boolean) {
    val place = UnfoldPlace()
    private var isOpen = isThere
    private var part: PlacePart? = null

    /** Whether it is in the page: until it is shut. */
    var isListed by mutableStateOf(isThere)
        private set

    fun show(isThere: Boolean, unfolds: ListUnfolds) {
        if (isThere == isOpen) return
        isOpen = isThere
        isListed = true
        val moved = part ?: PlacePart(place, if (isThere) 0f else 1f).also { part = it }
        unfolds.move(moved, isThere) {
            part = null
            isListed = isOpen
        }
    }
}

/** Where something is in a list that may unfold there. */
internal class UnfoldPlace {
    var height = 0
        private set
    private var at: LayoutCoordinates? = null

    fun topIn(list: LayoutCoordinates): Float? =
        at?.takeIf { it.isAttached && list.isAttached }?.let { list.localPositionOf(it).y }

    val on: Modifier = Modifier.layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        height = placeable.height
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }.onPlaced { at = it }
}

/** What unfolds in a list, from [top] on and [height] high there, open by [share]. */
internal class Gap(val top: Float, val height: Float, val share: Float)

/** What is seen between [top] and [foot] lies [up] further down in the list; it ends in what is open by [share]. */
internal data class Band(val top: Float, val foot: Float, val up: Float, val share: Float)

/** A list [height] high with [gaps] in it as it is drawn: each band down to where a gap is uncovered, then the rest. */
internal fun bandsOf(gaps: List<Gap>, height: Float): List<Band> {
    val bands = ArrayList<Band>(gaps.size + 1)
    var top = 0f
    var up = 0f
    var end = Float.NEGATIVE_INFINITY
    gaps.sortedBy { it.top }.forEach { gap ->
        // One in another goes with that
        if (gap.top < end) return@forEach
        val foot = (gap.top - up + gap.height * gap.share).coerceAtLeast(top)
        bands += Band(top, foot, up, gap.share)
        top = foot
        up += gap.height * (1 - gap.share)
        end = gap.top + gap.height
    }
    bands += Band(top, height.coerceAtLeast(top), up, share = 1f)
    return bands
}

internal fun LazyListLayoutInfo.itemOf(key: Any) = visibleItemsInfo.fastFirstOrNull { it.key == key }
