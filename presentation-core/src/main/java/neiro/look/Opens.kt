package neiro.look

import android.view.Window
import androidx.annotation.StyleRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.DropdownMenuPopupPositionProvider
import androidx.compose.material3.ExposedDropdownMenuBoxScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import tachiyomi.presentation.core.R
import kotlin.math.ceil
import kotlin.math.floor
import androidx.compose.material3.AlertDialog as MaterialAlertDialog
import androidx.compose.material3.DropdownMenuPopup as MaterialDropdownMenuPopup
import androidx.compose.material3.ExposedDropdownMenu as MaterialExposedDropdownMenu

// How menus and dialogs open and close. Sheets do by LookMotion.scheme

/** Material's popup of a menu, opened by the look. */
@Composable
fun DropdownMenuPopup(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    popupPositionProvider: DropdownMenuPopupPositionProvider,
    properties: PopupProperties,
    width: Modifier = Modifier.width(IntrinsicSize.Max),
    content: @Composable ColumnScope.() -> Unit,
) {
    // A closed menu costs next to nothing: there is one in each row
    var isThere by remember { mutableStateOf(expanded) }
    if (expanded) isThere = true
    if (!isThere) return
    val opening = LocalLookParts.current.menuOpening { popupPositionProvider.transformOrigin }
    if (opening == null) {
        MaterialDropdownMenuPopup(
            expanded = expanded,
            onDismissRequest = onDismissRequest,
            modifier = Modifier.untouchedIf(!expanded),
            popupPositionProvider = popupPositionProvider,
            properties = properties,
            content = content,
        )
        return
    }
    val alpha = remember { Animatable(1f) }
    LaunchedEffect(expanded) {
        alpha.animateTo(if (expanded) 1f else 0f, fadesAway)
        if (!expanded) isThere = false
    }
    Popup(popupPositionProvider, onDismissRequest, properties) {
        Column(
            modifier = width
                .untouchedIf(!expanded)
                .graphicsLayer { this.alpha = alpha.value }
                .reveal(opening, withWindow = true),
            content = content,
        )
    }
}

/** While it [isClosing] nothing in it takes a touch: what is still seen would do it twice. */
fun Modifier.untouchedIf(isClosing: Boolean): Modifier = if (!isClosing) {
    this
} else {
    pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
        }
    }
}

/**
 * What a menu lies on, in place of the [standard]: lighter than a dark page, where there is next to no shadow, and lighter
 * still over a sheet's groups. To be asked for outside the menu, whose own window doesn't tell what is under it.
 */
@Composable
fun lookMenuGround(standard: Color): Color =
    menuGround(LocalLook.current, MaterialTheme.colorScheme, standard, LocalView.current.parent is DialogWindowProvider)

/** [lookMenuGround] with the colours of [scheme]. */
fun menuGround(look: Look, scheme: ColorScheme, standard: Color, isOverSheet: Boolean): Color {
    if (scheme.surface.luminance() >= 0.5f) return standard
    val ground = scheme.surfaceContainerHighest
    if (look != Look.MATERIAL) {
        // Line has no groups on a sheet that it could be taken for
        return if (isOverSheet && look != Look.LINE) lerp(ground, scheme.onSurface, 0.08f) else ground
    }
    // A sheet's groups are its ink at 7 %, so this is as far above them as they are above the sheet
    val lifted = if (!isOverSheet && ground != scheme.surface) {
        ground
    } else {
        scheme.onSurface.copy(alpha = 0.15f).compositeOver(scheme.surfaceContainerHigh)
    }
    // Tokyo Night's icons are too weak for a lighter ground than its own
    return if (contrast(scheme.onSurfaceVariant, lifted) < ICON_CONTRAST) standard else lifted
}

private fun contrast(one: Color, other: Color): Float {
    val (dark, light) = listOf(one.luminance(), other.luminance()).sorted()
    return (light + 0.05f) / (dark + 0.05f)
}

/** The least an icon needs to be told from its ground. */
private const val ICON_CONTRAST = 3f

/** The choices under a field, Material's or opened by the look. */
@Composable
fun ExposedDropdownMenuBoxScope.ExposedDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier,
    shape: Shape,
    containerColor: Color,
    content: @Composable ColumnScope.() -> Unit,
) {
    val from = remember { UnderField() }
    if (LocalLookParts.current.menuOpening { from.transformOrigin } == null) {
        MaterialExposedDropdownMenu(
            modifier = modifier,
            expanded = expanded,
            onDismissRequest = onDismissRequest,
            shape = shape,
            containerColor = containerColor,
            content = content,
        )
        return
    }
    DropdownMenuPopup(
        expanded,
        onDismissRequest,
        from,
        PopupProperties(focusable = true),
        Modifier.exposedDropdownSize(),
    ) {
        Surface(
            shape = shape,
            color = containerColor,
            tonalElevation = MenuDefaults.TonalElevation,
            shadowElevation = MenuDefaults.ShadowElevation,
        ) {
            Column(
                modifier.padding(vertical = 8.dp).verticalScroll(rememberScrollState()),
                content = content,
            )
        }
    }
}

/** Under a field, or over it where there is no room. */
class UnderField : DropdownMenuPopupPositionProvider {
    override var transformOrigin by mutableStateOf(TransformOrigin(0.5f, 0f))
        private set

    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val above = anchorBounds.top - popupContentSize.height
        val isAbove = anchorBounds.bottom + popupContentSize.height > windowSize.height && above >= 0
        transformOrigin = TransformOrigin(0.5f, if (isAbove) 1f else 0f)
        return IntOffset(anchorBounds.left, if (isAbove) above else anchorBounds.bottom)
    }
}

/** Material's dialog, opened by the look. */
@Composable
fun AlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: @Composable (() -> Unit)? = null,
    icon: @Composable (() -> Unit)? = null,
    title: @Composable (() -> Unit)? = null,
    text: @Composable (() -> Unit)? = null,
    properties: DialogProperties = DialogProperties(),
) {
    val foot = remember { TitleFoot() }
    MaterialAlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = {
            LookDialogWindow()
            confirmButton()
        },
        modifier = modifier.onPlaced { foot.dialog = it }.then(lookDialogOpening(foot::y)),
        dismissButton = dismissButton,
        icon = icon,
        title = title?.let { { Box(Modifier.onPlaced(foot::place)) { it() } } },
        text = text,
        properties = properties,
    )
}

/** Where a dialog's title ends in it. */
private class TitleFoot {
    var dialog: LayoutCoordinates? = null

    /** NaN without a title. */
    var y by mutableFloatStateOf(Float.NaN)
        private set

    fun place(title: LayoutCoordinates) {
        val dialog = dialog?.takeIf { it.isAttached } ?: return
        y = dialog.localPositionOf(title, Offset(0f, title.size.height.toFloat())).y
    }
}

/** Goes on what a dialog's window shows; [titleFoot] is where its title ends, read while drawing, NaN without one. */
@Composable
fun lookDialogOpening(titleFoot: () -> Float = { Float.NaN }): Modifier =
    LocalLookParts.current.dialogOpening(titleFoot)?.let { Modifier.reveal(it, withWindow = true) } ?: Modifier

/** In a dialog: its window comes and goes as the look's do, or as Android's. */
@Composable
fun LookDialogWindow() {
    LocalLookParts.current.dialogWindow?.let { WindowOpens(it) }
}

/**
 * In a sheet's window, which doesn't move: what it shows does. One that is taken away before that has gone, as when
 * something in it is picked, fades with its window.
 */
@Composable
fun SheetWindow() = WindowOpens(R.style.NeiroWindow)

/**
 * Closes a dialog that shows a picture on a surface of its own: that would be gone at once, and the rest fade after it.
 * So the whole window fades first, and only then is it [closed].
 */
@Stable
class WindowFade internal constructor(private val scope: CoroutineScope, private val closed: State<() -> Unit>) :
    () -> Unit {
    private var window: Window? = null
    private var job: Job? = null

    /** Goes in the dialog, which comes as the look's do, but for the line or the cut: they can't go over the picture. */
    @Composable
    fun Opens() {
        window = (LocalView.current.parent as? DialogWindowProvider)?.window
        if (LocalLookParts.current.dialogWindow != null) WindowOpens(R.style.NeiroWindow_FadesIn)
    }

    override fun invoke() {
        if (job != null) return
        job = scope.launch {
            window?.let { fade(it) }
            closed.value()
        }
    }

    private suspend fun fade(window: Window) {
        val dim = window.attributes.dimAmount
        animate(1f, 0f, animationSpec = fadesAway) { left, _ ->
            window.attributes = window.attributes.apply {
                alpha = left
                dimAmount = dim * left
            }
        }
    }
}

@Composable
fun rememberWindowFade(onClosed: () -> Unit): WindowFade {
    val scope = rememberCoroutineScope()
    val closed = rememberUpdatedState(onClosed)
    return remember(scope) { WindowFade(scope, closed) }
}

@Composable
private fun WindowOpens(@StyleRes motion: Int) {
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window
    DisposableEffect(window, motion) {
        window?.setWindowAnimations(motion)
        onDispose {}
    }
}

/** How a sheet in the middle of a tablet fades in, or out: [or] is Mihon's. In a look its window and its cut open it. */
@Composable
fun lookPaneFade(isIn: Boolean, or: FiniteAnimationSpec<Float>): FiniteAnimationSpec<Float> = when {
    LocalLookParts.current.dialogWindow == null -> or
    isIn -> snap()
    else -> fadesAway
}

private val fadesAway: FiniteAnimationSpec<Float> = tween(LookMotion.AWAY_MS, easing = LinearEasing)

/**
 * The heights of the pages of a sheet with tabs. On the way from one to the next it is as much higher or lower as it has
 * got there; the pager itself stays as high as the higher one until that is over.
 */
class TabHeights internal constructor(pager: PagerState) {
    /** Noted while the pager measures them, which is right before they are used. */
    private val heights = mutableMapOf<Int, Int>()

    /** Goes on the pager. */
    val sheet: Modifier = Modifier.layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        val height = between(heights, pager.currentPage + pager.currentPageOffsetFraction)
        layout(placeable.width, height?.coerceAtMost(placeable.height) ?: placeable.height) { placeable.place(0, 0) }
    }

    /** Goes on what is on [page]. */
    fun of(page: Int): Modifier = Modifier.layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        heights[page] = placeable.height
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }

    companion object {
        /** The height [at] a place between two pages, null while one of theirs isn't known. */
        fun between(heights: Map<Int, Int>, at: Float): Int? {
            val from = heights[floor(at).toInt()] ?: return null
            val to = heights[ceil(at).toInt()] ?: return null
            return lerp(from, to, at - floor(at))
        }
    }
}

@Composable
fun rememberTabHeights(pager: PagerState): TabHeights = remember(pager) { TabHeights(pager) }
