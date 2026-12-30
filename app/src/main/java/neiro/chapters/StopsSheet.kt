package neiro.chapters

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.AnchoredDraggableDefaults
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.anchoredDraggable
import androidx.compose.foundation.gestures.animateTo
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import neiro.look.SheetWindow
import neiro.look.lookSheetShape
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import kotlin.math.roundToInt

/** Where a [StopsSheet] rests. */
internal enum class SheetStop { HIDDEN, COLLAPSED, EXPANDED }

/**
 * A modal bottom sheet of [header], [body] and [footer] that rests fully open, or, given [collapsedBody], also
 * collapsed to the header, the body's first [collapsedBody] pixels (0 while unknown) and the footer, at most
 * [COLLAPSED_FRACTION] of the screen. The sheet drags and flings between its stops, a scroll of the body moves it
 * first, and the footer stays on screen at every stop. The scrim, Back and the handle's accessibility actions close it.
 *
 * @param footer gets a function that closes the sheet.
 */
@Composable
internal fun StopsSheet(
    onDismissRequest: () -> Unit,
    collapsedBody: (() -> Int)?,
    header: @Composable () -> Unit,
    body: @Composable () -> Unit,
    footer: @Composable (hide: () -> Unit) -> Unit,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
) {
    val state = remember { AnchoredDraggableState(SheetStop.HIDDEN) }
    val scope = rememberCoroutineScope()
    val comes = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val goes = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val hide: () -> Unit = { scope.launch { state.animateTo(SheetStop.HIDDEN, goes) } }
    val dismiss by rememberUpdatedState(onDismissRequest)
    LaunchedEffect(state) {
        snapshotFlow { state.anchors.size }.first { it > 1 }
        val open = if (state.anchors.hasPositionFor(SheetStop.COLLAPSED)) SheetStop.COLLAPSED else SheetStop.EXPANDED
        state.animateTo(open, comes)
        snapshotFlow { state.settledValue }.first { it == SheetStop.HIDDEN }
        dismiss()
    }
    val scrimColor = MaterialTheme.colorScheme.scrim
    Dialog(
        onDismissRequest = hide,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect { window?.setDimAmount(0f) }
        SheetWindow()
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val room = constraints.maxHeight
            val topInset = WindowInsets.statusBars.getTop(LocalDensity.current)
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) { detectTapGestures { hide() } },
            ) {
                val offset = state.offset.takeUnless { it.isNaN() } ?: room.toFloat()
                val shown = ((room - offset) / (room - state.restingOffset(room))).coerceIn(0f, 1f)
                drawRect(scrimColor, alpha = SCRIM_ALPHA * shown)
            }
            val fling = AnchoredDraggableDefaults.flingBehavior(state = state, animationSpec = comes)
            val connection = remember(state, fling) { SheetScrollConnection(state, fling) }
            Surface(
                shape = lookSheetShape(or = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)),
                color = containerColor,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .widthIn(max = 640.dp)
                    .fillMaxWidth()
                    .offset { IntOffset(0, (state.offset.takeUnless { it.isNaN() } ?: room.toFloat()).roundToInt()) }
                    .nestedScroll(connection)
                    .anchoredDraggable(
                        state = state,
                        orientation = Orientation.Vertical,
                        flingBehavior = fling,
                    ),
            ) {
                SheetLayout(
                    state = state,
                    room = room,
                    maxHeight = room - topInset,
                    collapsedBody = collapsedBody,
                    header = {
                        Column {
                            DragHandle(state = state, onHide = hide)
                            header()
                        }
                    },
                    body = body,
                    footer = {
                        Column(
                            modifier = Modifier
                                .background(containerColor)
                                .navigationBarsPadding(),
                        ) {
                            footer(hide)
                        }
                    },
                )
            }
        }
    }
}

/** The offset the sheet first rests at: collapsed when it can be, else open. */
private fun AnchoredDraggableState<SheetStop>.restingOffset(room: Int): Float = when {
    anchors.hasPositionFor(SheetStop.COLLAPSED) -> anchors.positionOf(SheetStop.COLLAPSED)
    anchors.hasPositionFor(SheetStop.EXPANDED) -> anchors.positionOf(SheetStop.EXPANDED)
    else -> 0f
}.coerceAtMost(room - 1f)

@Composable
private fun SheetLayout(
    state: AnchoredDraggableState<SheetStop>,
    room: Int,
    maxHeight: Int,
    collapsedBody: (() -> Int)?,
    header: @Composable () -> Unit,
    body: @Composable () -> Unit,
    footer: @Composable () -> Unit,
) {
    Layout(contents = listOf(header, body, footer)) {
            (headerMeasurables, bodyMeasurables, footerMeasurables),
            constraints,
        ->
        val loose = Constraints(maxWidth = constraints.maxWidth, maxHeight = maxHeight.coerceAtLeast(0))
        val headerPlaceable = headerMeasurables.single().measure(loose)
        val footerPlaceable = footerMeasurables.single().measure(loose)
        val chrome = headerPlaceable.height + footerPlaceable.height
        val bodyPlaceable = bodyMeasurables.single()
            .measure(loose.copy(maxHeight = (maxHeight - chrome).coerceAtLeast(0)))
        val height = chrome + bodyPlaceable.height
        val collapsedLimit = (room * COLLAPSED_FRACTION).toInt()
        val collapsed = collapsedBody?.invoke()
            ?.let { if (it > 0) minOf(chrome + it, collapsedLimit) else collapsedLimit }
            ?.takeIf { it < height }
        val anchors = DraggableAnchors {
            SheetStop.HIDDEN at room.toFloat()
            if (collapsed != null) SheetStop.COLLAPSED at (room - collapsed).toFloat()
            SheetStop.EXPANDED at (room - height).toFloat()
        }
        if (!state.anchors.samePositions(anchors)) {
            val target = state.targetValue.takeIf(anchors::hasPositionFor) ?: SheetStop.EXPANDED
            state.updateAnchors(anchors, target)
        }
        layout(constraints.maxWidth, height) {
            headerPlaceable.place(0, 0)
            bodyPlaceable.place(0, headerPlaceable.height)
            // The footer rises with the bottom of the screen while the sheet is partly below it
            val offset = state.offset.takeUnless { it.isNaN() } ?: room.toFloat()
            val visible = (room - offset).roundToInt()
            val footerY = minOf(height, visible)
                .minus(footerPlaceable.height)
                .coerceAtLeast(headerPlaceable.height)
            footerPlaceable.place(0, footerY, zIndex = 1f)
        }
    }
}

private fun DraggableAnchors<SheetStop>.samePositions(other: DraggableAnchors<SheetStop>): Boolean =
    SheetStop.entries.all { stop ->
        hasPositionFor(stop) == other.hasPositionFor(stop) &&
            (!hasPositionFor(stop) || positionOf(stop) == other.positionOf(stop))
    }

/** The handle: drags with the sheet, and offers expand, collapse and close to accessibility services. */
@Composable
private fun DragHandle(state: AnchoredDraggableState<SheetStop>, onHide: () -> Unit) {
    val scope = rememberCoroutineScope()
    val motion = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val expand = stringResource(MR.strings.neiro_sheet_expand)
    val collapse = stringResource(MR.strings.neiro_sheet_collapse)
    val close = stringResource(MR.strings.action_close)
    val description = stringResource(MR.strings.neiro_sheet_handle)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {
                contentDescription = description
                val canCollapse = state.anchors.hasPositionFor(SheetStop.COLLAPSED)
                customActions = listOfNotNull(
                    CustomAccessibilityAction(expand) {
                        scope.launch { state.animateTo(SheetStop.EXPANDED, motion) }
                        true
                    }
                        .takeIf { state.currentValue == SheetStop.COLLAPSED },
                    CustomAccessibilityAction(collapse) {
                        scope.launch { state.animateTo(SheetStop.COLLAPSED, motion) }
                        true
                    }
                        .takeIf { canCollapse && state.currentValue == SheetStop.EXPANDED },
                    CustomAccessibilityAction(close) {
                        onHide()
                        true
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        if (neiro.look.lookSheetTop()) return@Box
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = HANDLE_ALPHA),
            modifier = Modifier.padding(vertical = 16.dp).size(width = 32.dp, height = 4.dp),
        ) {}
    }
}

/** Moves the sheet before the body scrolls up, and after it has scrolled to its top on the way down. */
private class SheetScrollConnection(
    private val state: AnchoredDraggableState<SheetStop>,
    private val fling: FlingBehavior,
) : NestedScrollConnection {

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        val delta = available.y
        if (delta >= 0f || source != NestedScrollSource.UserInput) return Offset.Zero
        return Offset(0f, state.dispatchRawDelta(delta))
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput) return Offset.Zero
        return Offset(0f, state.dispatchRawDelta(available.y))
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        val velocity = available.y
        if (velocity >= 0f || state.offset.isNaN() || state.offset <= state.anchors.minPosition()) return Velocity.Zero
        settle(velocity)
        return available
    }

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
        settle(available.y)
        return available
    }

    /** Flings the sheet to the stop [velocity] picks. */
    private suspend fun settle(velocity: Float) {
        state.anchoredDrag {
            val scrollScope = object : ScrollScope {
                override fun scrollBy(pixels: Float): Float {
                    val old = state.offset
                    dragTo(old + pixels)
                    return state.offset - old
                }
            }
            with(fling) { scrollScope.performFling(velocity) }
        }
    }
}

/** The most of the screen the collapsed sheet takes. */
private const val COLLAPSED_FRACTION = 0.65f

/** What is behind a sheet that dims the page itself. */
internal const val SCRIM_ALPHA = 0.32f

private const val HANDLE_ALPHA = 0.4f
