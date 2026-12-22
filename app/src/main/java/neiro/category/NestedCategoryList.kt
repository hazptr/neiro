package neiro.category

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import logcat.LogPriority
import mihon.core.metro.AppCoroutineScope
import mihon.core.metro.metroGraph
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.category.model.Category
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.components.material.topSmallPaddingValues
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.plus
import kotlin.math.max
import kotlin.math.min

/** How far a child's content is indented, and how far a row is dragged sideways to nest or un-nest it. */
private val Indent = 24.dp

/**
 * Categories settings' list (Mihon's `CategoryContent`), drawn as the hierarchy: a parent and its children share a card.
 * The drag handle also drags sideways: right nests the row under the top-level category above it, left un-nests it.
 * Returns true: it drew.
 */
@Composable
fun categoryList(
    categories: List<Category>,
    lazyListState: LazyListState,
    paddingValues: PaddingValues,
    onClickRename: (Category) -> Unit,
    onClickDelete: (Category) -> Unit,
): Boolean {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val nesting = remember { context.metroGraph<CategoryNestingGraph>().categoryNesting }
    // Order and nestings read together, so the list never shows one changed without the other
    val stored by remember { nesting.parents.observeRows() }.collectAsState(initial = null)
    val density = LocalDensity.current
    val indentPx = with(density) { Indent.toPx() }
    // The finger's sideways distance counts towards the end of the line, where the indent grows
    val towardsEnd = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
    val drag = remember { NestDrag() }
    val byId = remember(categories) { categories.associateBy { it.id } }

    val reorderableState = rememberReorderableLazyListState(lazyListState, paddingValues) { from, to ->
        drag.reorder(from.key as Long, to.key as Long)
    }

    // Closed library views aren't in [categories]: their rows stay where they are, out of the list
    fun shownOf(rows: List<NestRow>) = rows.filter { it.id in byId }

    LaunchedEffect(stored, byId) {
        stored?.let { drag.update(shownOf(it), it.mapNotNullTo(HashSet()) { row -> row.parent }) }
    }

    fun apply(before: List<NestRow>, after: List<NestRow>) {
        if (after == before) return
        drag.hold(after)
        val all = stored
        scope.launch {
            val saved = nesting.save(context, if (all == null) after else CategoryTree.withHidden(after, all))
            drag.show(saved?.let(::shownOf))
        }
    }

    // While a row is dragged, the cards show where it lands: the card it would join takes it in and is highlighted
    val draggingId = drag.draggingId
    val landing = drag.landing()
    val shown = drag.rows.mapNotNull { row ->
        when {
            row.id != draggingId -> row
            landing != null -> NestRow(row.id, landing)
            else -> null
        }
    }
    val segments = shown.map { it.id }.zip(CategoryTree.segments(shown)).toMap()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = lazyListState,
        contentPadding = paddingValues +
            topSmallPaddingValues +
            PaddingValues(horizontal = MaterialTheme.padding.medium),
    ) {
        items(items = drag.rows, key = { it.id }) { row ->
            val category = byId[row.id] ?: return@items
            ReorderableItem(reorderableState, row.id) { isDragging ->
                LaunchedEffect(isDragging) {
                    if (isDragging) {
                        drag.start(row.id)
                    } else {
                        drag.stop(row.id)?.let { (before, after) -> apply(before, after) }
                    }
                }
                val level = if (row.parent != null) indentPx else 0f
                val dragged = drag.inset(row.id, row.parent != null, indentPx)
                val lifted = dragged != null
                // Where the content starts, and where the card starts: a lifted row is a card of its own
                val inset = remember { Animatable(level) }
                val cardInset = remember { Animatable(0f) }
                LaunchedEffect(level, dragged) {
                    if (dragged != null) {
                        inset.snapTo(dragged)
                        cardInset.snapTo(dragged)
                    } else {
                        launch { cardInset.animateTo(0f) }
                        inset.animateTo(level)
                    }
                }
                val nestTo = CategoryTree.nest(drag.rows, row.id, drag.parents)
                val unnestTo = CategoryTree.unnest(drag.rows, row.id)
                val nestLabel = stringResource(MR.strings.neiro_category_nest)
                val unnestLabel = stringResource(MR.strings.neiro_category_unnest)
                Box(
                    modifier = Modifier
                        .animateItem()
                        .pointerInput(row.id, towardsEnd) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                do {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    drag.move(
                                        row.id,
                                        (change.position.x - down.position.x) * towardsEnd,
                                        indentPx,
                                        haptic,
                                    )
                                } while (change.pressed)
                            }
                        }
                        .semantics {
                            customActions = listOfNotNull(
                                nestTo?.let {
                                    CustomAccessibilityAction(nestLabel) {
                                        apply(drag.rows.toList(), it)
                                        true
                                    }
                                },
                                unnestTo?.let {
                                    CustomAccessibilityAction(unnestLabel) {
                                        apply(drag.rows.toList(), it)
                                        true
                                    }
                                },
                            )
                        },
                ) {
                    val parent = if (lifted) landing else row.parent
                    NestedCategoryRow(
                        category = category,
                        segment = segments[row.id] ?: Segment.Single,
                        child = parent != null,
                        lifted = lifted,
                        highlighted = !lifted && landing != null && (row.id == landing || row.parent == landing),
                        cardStart = with(density) { cardInset.value.toDp() },
                        contentStart = with(density) { max(inset.value - cardInset.value, 0f).toDp() },
                        onRename = { onClickRename(category) },
                        onDelete = { onClickDelete(category) },
                    )
                }
            }
        }
    }
    return true
}

/** The list's rows and the drag in progress. */
private class NestDrag {
    val rows = mutableStateListOf<NestRow>()

    private var dragging by mutableStateOf<Long?>(null)

    /** The row being dragged. */
    val draggingId: Long? get() = dragging
    private var before: List<NestRow> = emptyList()
    private var children: List<NestRow> = emptyList()
    private var dx by mutableFloatStateOf(0f)
    private var intent by mutableIntStateOf(0)

    /** Whether a save is running: its rows show until [show] gives the state it left. */
    private var held = false

    /** The database's state last seen; it shows when no drag or save is in the way. */
    private var latest: List<NestRow>? = null

    /** The rows with children, those left out of the list (closed views) included: they can't nest. */
    var parents: Set<Long> by mutableStateOf(emptySet())
        private set

    /** The database's [stored] rows shown, and every row with children, [parents]. */
    fun update(stored: List<NestRow>, parents: Set<Long>) {
        this.parents = parents
        latest = stored
        if (!held && dragging == null) set(stored)
    }

    fun hold(after: List<NestRow>) {
        held = true
        set(after)
    }

    /** The save ended: shows [stored], the state it left, or the last state seen when reading it failed. */
    fun show(stored: List<NestRow>?) {
        held = false
        if (stored != null) latest = stored
        if (dragging == null) latest?.let(::set)
    }

    /** The library moved the dragged row from [fromId]'s place to [toId]'s; it may report a move before the drag. */
    fun reorder(fromId: Long, toId: Long) {
        start(fromId)
        val from = rows.indexOfFirst { it.id == fromId }
        val to = rows.indexOfFirst { it.id == toId }
        if (from < 0 || to < 0) return
        rows.add(to, rows.removeAt(from))
    }

    /** A parent's children leave the list while it's dragged and come back under it at the drop. */
    fun start(id: Long) {
        if (dragging == id) return
        dragging = id
        before = rows.toList()
        children = before.filter { it.parent == id }
        rows.removeAll { it.parent == id }
        dx = 0f
        intent = 0
    }

    /** The parent the dragged row would get if dropped now; null for top-level, a refused nest or no drag. */
    fun landing(): Long? {
        val id = dragging ?: return null
        return CategoryTree.drop(rows.toList(), children, id, intent, parents)?.firstOrNull { it.id == id }?.parent
    }

    /** Ends the drag of [id]: the rows before it and after the drop. */
    fun stop(id: Long): Pair<List<NestRow>, List<NestRow>>? {
        if (dragging != id) return null
        dragging = null
        val after = CategoryTree.drop(rows.toList(), children, id, intent, parents) ?: before
        // Nothing to save: what changed in the database during the drag shows now
        set(if (after == before && !held) latest ?: before else after)
        dx = 0f
        intent = 0
        return before to after
    }

    /** The finger is [x] sideways from where it went down on [id]'s row; [indent] is the nesting distance. */
    fun move(id: Long, x: Float, indent: Float, haptic: HapticFeedback) {
        if (dragging != id) return
        dx = x
        val child = before.firstOrNull { it.id == id }?.parent != null
        val next = when {
            x >= indent && !child && children.isEmpty() && id !in parents -> 1
            x <= -indent && child -> -1
            x >= indent && child -> 1
            else -> 0
        }
        if (next != intent) {
            // A tick when the row reaches or leaves the other level
            if (shifted(child, next) != shifted(child, intent)) {
                haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
            }
            intent = next
        }
    }

    private fun shifted(child: Boolean, intent: Int) = if (child) intent < 0 else intent > 0

    /** The start inset of [id]'s row while it's dragged, following the finger between the two levels; else null. */
    fun inset(id: Long, child: Boolean, indent: Float): Float? {
        if (dragging != id) return null
        val base = if (child) indent else 0f
        val most = if (children.isEmpty() && id !in parents) indent else 0f
        return min(max(base + dx, 0f), most)
    }

    private fun set(list: List<NestRow>) {
        if (list == rows) return
        rows.clear()
        rows.addAll(list)
    }
}

/** Saves the categories list: its nestings and order, in [CategoryParents]. */
@Inject
class CategoryNesting(
    val parents: CategoryParents,
    @AppCoroutineScope private val appScope: CoroutineScope,
) {
    private val saves = Mutex()

    /**
     * Stores [rows] ([CategoryParents.store]), one save at a time, finishing in the app's scope when the screen goes.
     * Returns the list as stored after it (unchanged when a nesting was refused), or null when reading it failed. A
     * failed write is logged and toasted.
     */
    suspend fun save(context: Context, rows: List<NestRow>): List<NestRow>? {
        val app = context.applicationContext
        return appScope.async(Dispatchers.IO) {
            saves.withLock {
                try {
                    // A refused nesting (the categories changed meanwhile) shows as the list put back
                    if (!parents.store(rows)) logcat { "Category nesting refused" }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logcat(LogPriority.ERROR, e)
                    withContext(Dispatchers.Main) { app.toast(MR.strings.internal_error) }
                }
                try {
                    parents.rows()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logcat(LogPriority.ERROR, e)
                    null
                }
            }
        }.await()
    }
}

@ContributesTo(AppScope::class)
interface CategoryNestingGraph {
    val categoryNesting: CategoryNesting
}
