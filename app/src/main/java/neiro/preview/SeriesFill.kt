package neiro.preview

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import eu.kanade.tachiyomi.ui.manga.MangaViewModel
import eu.kanade.tachiyomi.util.system.animatorDurationScale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import neiro.related.ExistingOnly
import tachiyomi.domain.source.model.StubSource
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * The header's loading and fill motion for one visit of a series page. A series opened without its details shows
 * skeletons where the author line, description and tags will go while the screen's first refresh runs; when the
 * details land, the lines fade in and rise one after another, numbers count up and tags pop in. A refresh that ends
 * without details fades the skeletons out quickly. A series that already has its details shows everything at once,
 * and so does every later change. A refresh of a series whose details are shown runs a shimmer over the header's text
 * instead (nothing is replaced); when it ends, numbers count on from their old value and changed text crossfades.
 * With animations off in the system, nothing moves.
 */
@Stable
class SeriesFill internal constructor(
    internal val reducedMotion: Boolean,
    startsLoading: Boolean,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    internal enum class Phase {
        /** Opened with its details: nothing animates in. */
        Static,

        /** Waiting for the first refresh: skeletons. */
        Loading,

        /** The details (or the failure) arrived during this visit: lines that appear now animate in. */
        Filling,

        /** The fill is over; behaves as [Static]. */
        Done,
    }

    internal var phase by mutableStateOf(if (startsLoading) Phase.Loading else Phase.Static)
        private set

    /** The refresh ended without details: the skeletons only fade out, quickly and all at once. */
    internal var failed by mutableStateOf(false)
        private set

    /** Whether the description and tag slots stay in place without content, so their skeletons can fade out. */
    internal var holdsSlots by mutableStateOf(startsLoading)

    /** Whether the screen's first refresh has finished. */
    internal var refreshOver by mutableStateOf(false)
        private set

    /** The shimmer's place in its sweep, 0 to 1; read in the draw phase only. */
    internal val shimmer = mutableFloatStateOf(0f)

    /** Whether the refresh shimmer is on screen, its layers in place; changes only as it starts and once it faded. */
    internal var glinting by mutableStateOf(false)
        private set

    /** The refresh shimmer's strength, 0 to 1; read in the draw phase only. */
    internal val glint = Animatable(0f)

    private var sawRefresh = false
    private var fillStart = 0L

    internal val loading: Boolean get() = phase == Phase.Loading

    /** Whether a line composed now animates in. */
    internal val revealsNew: Boolean get() = phase == Phase.Filling && !reducedMotion

    /** Whether the header's slots animate their height changes. */
    internal val animatesSize: Boolean get() = (phase == Phase.Loading || phase == Phase.Filling) && !reducedMotion

    /** How long one line takes to come in. */
    internal val lineMs: Int get() = if (failed) FAIL_MS else LINE_MS

    internal val sizeSpec: FiniteAnimationSpec<IntSize>
        get() = tween(lineMs + SIZE_EXTRA_MS, easing = EmphasizedDecelerate)

    internal fun <T> crossfadeSpec(): FiniteAnimationSpec<T> = if (reducedMotion) snap() else tween(CROSSFADE_MS)

    /** Follows the screen's state: [initialized] is the series' details, [refreshing] the screen's refresh. */
    internal fun update(initialized: Boolean, refreshing: Boolean) {
        if (refreshing) sawRefresh = true
        if (sawRefresh && !refreshing) refreshOver = true
        if (phase != Phase.Loading) return
        when {
            initialized -> start(failed = false)
            refreshOver -> start(failed = true)
        }
    }

    /** The screen reported the first refresh's error (it can start and fail between two of its states). */
    internal fun refreshFailed() {
        if (phase == Phase.Loading) start(failed = true)
    }

    /** No refresh ever started: stop waiting. */
    internal fun giveUpIfIdle() {
        if (phase == Phase.Loading && !sawRefresh) start(failed = true)
    }

    internal fun finish() {
        phase = Phase.Done
    }

    /** Shows the refresh shimmer while [shows], fading it in and out. */
    internal suspend fun followRefresh(shows: Boolean) {
        if (shows) {
            glinting = true
            glint.animateTo(1f, tween(GLINT_IN_MS, easing = LinearEasing))
        } else if (glinting) {
            glint.animateTo(0f, tween(GLINT_OUT_MS, easing = LinearEasing))
            glinting = false
        }
    }

    private fun start(failed: Boolean) {
        this.failed = failed
        fillStart = clock()
        phase = Phase.Filling
    }

    /** How long the line in reading-order [slot] still waits before it comes in. */
    internal fun delayFor(slot: Int): Long =
        if (failed) 0L else (fillStart + slot * STAGGER_MS - clock()).coerceAtLeast(0L)

    internal companion object {
        const val SLOT_ALT_TITLES = 0
        const val SLOT_AUTHOR = 1
        const val SLOT_RATING_LANGUAGE = 2
        const val SLOT_NUMBERS = 3
        const val SLOT_DESCRIPTION = 4
        const val SLOT_TAGS = 5
        const val SLOT_DETAILS = 6

        const val STAGGER_MS = 40L
        const val LINE_MS = 280
        const val FAIL_MS = 200
        const val COUNT_MS = 600
        const val CHIP_STAGGER_MS = 40
        const val CHIP_STEPS = 5
        const val SIZE_EXTRA_MS = 60
        const val CROSSFADE_MS = 220
        const val SHIMMER_MS = 1200L
        const val GLINT_IN_MS = 150
        const val GLINT_OUT_MS = 250

        /** How long empty slots stay after the fill starts: their skeletons fade out and their height shrinks. */
        const val HOLD_MS = 900L
        const val FAIL_HOLD_MS = 500L

        /** How long after the first refresh lines that appear still animate in (the facts land just before it). */
        const val SETTLE_MS = 1000L

        /** How long to wait for a refresh that never starts. */
        const val NO_REFRESH_MS = 4000L
    }
}

/** Material's emphasized decelerate curve. */
internal val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

private val RISE = 8.dp
private val SHIMMER_BAND = 120.dp

/** Past any slot's end: the slot has finished coming in. */
private const val SETTLED = 100_000f

private fun ease(fraction: Float): Float = EmphasizedDecelerate.transform(fraction.coerceIn(0f, 1f))

/**
 * The fill state of one series screen, following its details and first refresh. The refresh's end shows as the
 * screen's refreshing flag going off, or as its error message: a refresh that fails at once (no network) starts and
 * ends between two of the screen's states.
 */
@Composable
internal fun rememberSeriesFill(state: MangaViewModel.State.Success): SeriesFill {
    val context = LocalContext.current
    val manga = state.manga
    val fill = remember(manga.id) {
        SeriesFill(
            reducedMotion = context.animatorDurationScale == 0f,
            // A missing source can't refresh
            startsLoading = !manga.initialized && state.source !is StubSource,
        )
    }
    // The screen's own ViewModel, for its error message
    val owner = LocalViewModelStoreOwner.current
    val snackbars = remember(owner) {
        owner?.let { runCatching { ViewModelProvider.create(it, ExistingOnly)[MangaViewModel::class] }.getOrNull() }
            ?.snackbarHostState
    }
    val initialized = manga.initialized
    val refreshing = state.isRefreshingData
    LaunchedEffect(fill, initialized, refreshing) { fill.update(initialized, refreshing) }
    val phase = fill.phase
    // Only over details already shown: a first open keeps its skeletons and fill
    val glints = refreshing && initialized && !fill.reducedMotion &&
        (phase == SeriesFill.Phase.Static || phase == SeriesFill.Phase.Done)
    LaunchedEffect(fill, glints) { fill.followRefresh(glints) }
    val shines = !fill.reducedMotion && (phase == SeriesFill.Phase.Loading || fill.glinting)
    LaunchedEffect(fill, shines) {
        if (!shines) return@LaunchedEffect
        // One clock for every skeleton and line, so they all shine in the same place
        val start = withFrameMillis { it }
        while (true) {
            withInfiniteAnimationFrameMillis {
                fill.shimmer.floatValue = ((it - start) % SeriesFill.SHIMMER_MS) / SeriesFill.SHIMMER_MS.toFloat()
            }
        }
    }
    LaunchedEffect(fill, phase) {
        when (phase) {
            SeriesFill.Phase.Loading -> {
                if (snackbars != null) {
                    launch {
                        snapshotFlow { snackbars.currentSnackbarData }.first { it != null }
                        fill.refreshFailed()
                    }
                }
                delay(SeriesFill.NO_REFRESH_MS)
                fill.giveUpIfIdle()
            }
            SeriesFill.Phase.Filling -> {
                delay(if (fill.failed) SeriesFill.FAIL_HOLD_MS else SeriesFill.HOLD_MS)
                fill.holdsSlots = false
                snapshotFlow { fill.refreshOver }.first { it }
                delay(SeriesFill.SETTLE_MS)
                fill.finish()
            }
            else -> Unit
        }
    }
    return fill
}

internal enum class SlotMotion {
    /** Fades in and rises. */
    Rise,

    /** Fades in and rises, uncovered top down. */
    Wipe,

    /** Its chips pop in one after another (the content applies the chip modifiers itself). */
    Chips,
}

/**
 * A header line that has a skeleton: [skeleton] while loading, then [content] coming in at its place in the reading
 * order while the skeleton fades out. A null [content] (nothing arrived) just fades the skeleton out. [content] gets
 * the time since it started coming in, for its own motion (read it in the draw phase).
 */
@Composable
internal fun FillSlot(
    fill: SeriesFill,
    slot: Int,
    skeleton: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
    motion: SlotMotion = SlotMotion.Rise,
    alignment: Alignment = Alignment.TopStart,
    content: (@Composable (elapsed: () -> Float) -> Unit)?,
) {
    val loading = fill.loading
    val elapsed = remember { Animatable(if (loading || fill.revealsNew) 0f else SETTLED) }
    LaunchedEffect(loading) {
        if (loading || elapsed.value >= SETTLED) return@LaunchedEffect
        if (fill.reducedMotion) {
            elapsed.snapTo(SETTLED)
            return@LaunchedEffect
        }
        delay(fill.delayFor(slot))
        val chips = motion == SlotMotion.Chips && !fill.failed
        val end = fill.lineMs + if (chips) SeriesFill.CHIP_STAGGER_MS * SeriesFill.CHIP_STEPS else 0
        elapsed.animateTo(end.toFloat(), tween(end, easing = LinearEasing))
        elapsed.snapTo(SETTLED)
    }
    val settled by remember { derivedStateOf { elapsed.value >= SETTLED } }
    val background = MaterialTheme.colorScheme.background
    Box(
        modifier = modifier.then(if (fill.animatesSize) Modifier.animateContentSize(fill.sizeSpec) else Modifier),
        contentAlignment = alignment,
    ) {
        if (!loading && content != null) {
            val motionModifier = when (motion) {
                SlotMotion.Chips -> Modifier
                SlotMotion.Rise, SlotMotion.Wipe -> Modifier.graphicsLayer {
                    val progress = ease(elapsed.value / fill.lineMs)
                    // The wipe draws over the text, which a per-draw alpha would let show through
                    if (motion == SlotMotion.Rise) compositingStrategy = CompositingStrategy.ModulateAlpha
                    alpha = progress
                    translationY = (1f - progress) * RISE.toPx()
                }
            }
            val wipe = if (motion == SlotMotion.Wipe) {
                Modifier.drawWithContent {
                    drawContent()
                    val progress = ease(elapsed.value / fill.lineMs)
                    if (progress < 1f) {
                        val edge = WIPE_EDGE.toPx()
                        val top = -edge + progress * (size.height + edge)
                        drawRect(
                            brush = Brush.verticalGradient(
                                listOf(background.copy(alpha = 0f), background),
                                startY = top,
                                endY = top + edge,
                            ),
                            topLeft = Offset(0f, top),
                            size = Size(size.width, size.height - top),
                        )
                    }
                }
            } else {
                Modifier
            }
            Box(motionModifier.then(wipe)) { content { elapsed.value } }
        }
        if (loading || !settled) {
            skeleton(Modifier.graphicsLayer { alpha = 1f - ease(elapsed.value / fill.lineMs) })
        }
    }
}

private val WIPE_EDGE = 48.dp

/** The pop of tag chip [index] when its slot has been coming in for [elapsed] ms. */
internal fun Modifier.chipPop(fill: SeriesFill, index: Int, elapsed: () -> Float): Modifier = graphicsLayer {
    val start = index.coerceAtMost(SeriesFill.CHIP_STEPS) * SeriesFill.CHIP_STAGGER_MS
    val progress = ease((elapsed() - start) / fill.lineMs)
    alpha = progress
    val scale = CHIP_SCALE + (1f - CHIP_SCALE) * progress
    scaleX = scale
    scaleY = scale
}

private const val CHIP_SCALE = 0.92f

/**
 * A line without a skeleton (the facts the source may or may not send): fades in and rises at its place in the
 * reading order when it first appears during the fill, else shown as is. [grow]: also opens up its height, for a line
 * that arrives as a list item of its own.
 */
@Composable
internal fun Modifier.fillIn(fill: SeriesFill, slot: Int, grow: Boolean = false): Modifier {
    val progress = remember { Animatable(if (fill.revealsNew) 0f else 1f) }
    LaunchedEffect(progress) {
        if (progress.value >= 1f) return@LaunchedEffect
        delay(fill.delayFor(slot))
        progress.animateTo(1f, tween(fill.lineMs, easing = LinearEasing))
    }
    val opened = if (grow) {
        clipToBounds().layout { measurable, constraints ->
            val placeable = measurable.measure(constraints)
            val height = (placeable.height * ease(progress.value)).roundToInt()
            layout(placeable.width, height) { placeable.placeRelative(0, 0) }
        }
    } else {
        this
    }
    return opened.graphicsLayer {
        compositingStrategy = CompositingStrategy.ModulateAlpha
        val shown = ease(progress.value)
        alpha = shown
        translationY = (1f - shown) * RISE.toPx()
    }
}

/**
 * [value] formatted by [format]. Counts up from 0 after [delayMs] when [countUp], and from the old value whenever it
 * changes; every step goes through [format], in tabular figures, so the width moves little.
 */
@Composable
internal fun CountingText(
    value: Long,
    countUp: Boolean,
    delayMs: Long,
    reducedMotion: Boolean,
    format: (Long) -> String,
    style: TextStyle,
) {
    val progress = remember { Animatable(if (countUp && !reducedMotion) 0f else 1f) }
    var from by remember { mutableLongStateOf(if (countUp) 0L else value) }
    var to by remember { mutableLongStateOf(value) }
    LaunchedEffect(value) {
        if (value != to) {
            from = countValue(from, to, progress.value)
            to = value
            progress.snapTo(0f)
        } else if (progress.value >= 1f) {
            return@LaunchedEffect
        } else {
            delay(delayMs)
        }
        if (reducedMotion) {
            progress.snapTo(1f)
        } else {
            progress.animateTo(1f, tween(SeriesFill.COUNT_MS, easing = EmphasizedDecelerate))
        }
    }
    val tabular = remember(style) { style.copy(fontFeatureSettings = "tnum") }
    Text(format(countValue(from, to, progress.value)), style = tabular, maxLines = 1)
}

private fun countValue(from: Long, to: Long, progress: Float): Long =
    if (progress >= 1f) to else from + ((to - from) * progress.toDouble()).roundToLong()

/** A low-contrast bar with the shared shimmer passing over it; the shimmer is drawn, never composed. */
@Composable
private fun SkeletonBar(fill: SeriesFill, modifier: Modifier, shape: Shape = SKELETON_SHAPE) {
    val base = MaterialTheme.colorScheme.surfaceContainerHighest
    val shine = MaterialTheme.colorScheme.onSurface.copy(alpha = SHINE_ALPHA).compositeOver(base)
    val sweep = LocalWindowInfo.current.containerSize.width
    // Written on placement, read when drawing: the sweep runs across the window, so every bar shares its phase
    val left = remember { FloatArray(1) }
    Spacer(
        modifier
            .onPlaced { left[0] = it.positionInRoot().x }
            .drawWithCache {
                val outline = shape.createOutline(size, layoutDirection, this)
                val band = SHIMMER_BAND.toPx()
                val clear = shine.copy(alpha = 0f)
                onDrawBehind {
                    drawOutline(outline, base)
                    if (!fill.reducedMotion) {
                        val centre = -band + fill.shimmer.floatValue * (sweep + 2 * band) - left[0]
                        drawOutline(
                            outline,
                            Brush.horizontalGradient(listOf(clear, shine, clear), centre - band, centre + band),
                        )
                    }
                }
            },
    )
}

/**
 * The refresh shimmer: while [SeriesFill.glinting], the shared sweep shines on what this draws, its glyphs only, in a
 * layer of its own that exists only then. [visibleOnly]: the layer covers just the part on screen, for content that can
 * be taller than the screen.
 */
@Composable
internal fun Modifier.refreshGlint(fill: SeriesFill, visibleOnly: Boolean = false): Modifier {
    if (!fill.glinting) return this
    // Toward full contrast: the text is already close to onSurface, which would barely move it
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val element = GlintElement(fill, (if (dark) Color.White else Color.Black).copy(alpha = GLINT_ALPHA), visibleOnly)
    // The visible-only one makes its layer while drawing, as big as the part on screen
    return if (visibleOnly) {
        then(element)
    } else {
        graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.then(element)
    }
}

private data class GlintElement(
    val fill: SeriesFill,
    val color: Color,
    val visibleOnly: Boolean,
) : ModifierNodeElement<GlintNode>() {
    override fun create() = GlintNode(fill, color, visibleOnly)

    override fun update(node: GlintNode) {
        node.fill = fill
        node.color = color
        node.visibleOnly = visibleOnly
    }
}

private class GlintNode(var fill: SeriesFill, var color: Color, var visibleOnly: Boolean) :
    Modifier.Node(),
    DrawModifierNode {
    private val layerPaint = Paint()

    override fun ContentDrawScope.draw() {
        val strength = fill.glint.value
        val coordinates = requireLayoutCoordinates()
        if (strength <= 0f || !coordinates.isAttached) {
            drawContent()
            return
        }
        val root = coordinates.findRootCoordinates()
        val area = if (visibleOnly) {
            val shown = coordinates.boundsInRoot()
            Rect(coordinates.localPositionOf(root, shown.topLeft), shown.size).intersect(Rect(Offset.Zero, size))
        } else {
            Rect(Offset.Zero, size)
        }
        if (area.isEmpty) {
            drawContent()
            return
        }
        val band = SHIMMER_BAND.toPx()
        // The sweep runs across the window, as the skeletons' does, so every line shares its place
        val left = root.localPositionOf(coordinates, Offset.Zero).x
        val centre = -band + fill.shimmer.floatValue * (root.size.width + 2 * band) - left
        val shine = color.copy(alpha = color.alpha * strength)
        val brush = Brush.horizontalGradient(
            listOf(shine.copy(alpha = 0f), shine, shine.copy(alpha = 0f)),
            centre - band,
            centre + band,
        )
        if (visibleOnly) drawContext.canvas.saveLayer(area, layerPaint)
        drawContent()
        drawRect(brush, topLeft = area.topLeft, size = area.size, blendMode = BlendMode.SrcAtop)
        if (visibleOnly) drawContext.canvas.restore()
    }
}

private const val GLINT_ALPHA = 0.55f

private val SKELETON_SHAPE = RoundedCornerShape(6.dp)
private val BAR_HEIGHT = 12.dp
private const val SHINE_ALPHA = 0.08f

/** One bar where the author · status · source line goes, centred on its line height. */
@Composable
internal fun AuthorSkeleton(fill: SeriesFill, modifier: Modifier) {
    val line = with(LocalDensity.current) { MaterialTheme.typography.bodyMedium.lineHeight.toDp() }
    Box(modifier.fillMaxWidth().height(line), contentAlignment = Alignment.Center) {
        SkeletonBar(fill, Modifier.width(184.dp).height(BAR_HEIGHT))
    }
}

/** Three bars where the description goes, the last one shorter. */
@Composable
internal fun DescriptionSkeleton(fill: SeriesFill, modifier: Modifier) {
    val line = with(LocalDensity.current) { MaterialTheme.typography.bodyMedium.lineHeight.toDp() }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(top = 12.dp),
        verticalArrangement = Arrangement.spacedBy(line - BAR_HEIGHT),
    ) {
        SkeletonBar(fill, Modifier.fillMaxWidth().height(BAR_HEIGHT))
        SkeletonBar(fill, Modifier.fillMaxWidth().height(BAR_HEIGHT))
        SkeletonBar(fill, Modifier.fillMaxWidth(0.6f).height(BAR_HEIGHT))
    }
}

/** Three pills where the tags go. */
@Composable
internal fun TagsSkeleton(fill: SeriesFill, modifier: Modifier) {
    Row(
        modifier = modifier
            .padding(horizontal = 16.dp)
            .padding(top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val shape = MaterialTheme.shapes.small
        TAG_WIDTHS.forEach { SkeletonBar(fill, Modifier.width(it).height(32.dp), shape) }
    }
}

private val TAG_WIDTHS = listOf(72.dp, 96.dp, 60.dp)
