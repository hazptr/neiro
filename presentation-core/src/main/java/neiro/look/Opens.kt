package neiro.look

import androidx.annotation.StyleRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DropdownMenuPopupPositionProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import tachiyomi.presentation.core.R
import androidx.compose.material3.AlertDialog as MaterialAlertDialog
import androidx.compose.material3.DropdownMenuPopup as MaterialDropdownMenuPopup

// How menus and dialogs open and close. Sheets do by LookMotion.scheme

/** Material's popup of a menu, opened by the look. */
@Composable
fun DropdownMenuPopup(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    popupPositionProvider: DropdownMenuPopupPositionProvider,
    properties: PopupProperties,
    content: @Composable ColumnScope.() -> Unit,
) {
    val opening = LocalLookParts.current.menuOpening { popupPositionProvider.transformOrigin }
    if (opening == null) {
        MaterialDropdownMenuPopup(
            expanded = expanded,
            onDismissRequest = onDismissRequest,
            popupPositionProvider = popupPositionProvider,
            properties = properties,
            content = content,
        )
        return
    }
    val alpha = remember { Animatable(1f) }
    var isThere by remember { mutableStateOf(false) }
    LaunchedEffect(expanded) {
        if (expanded) {
            isThere = true
            alpha.animateTo(1f, fadesAway)
        } else if (isThere) {
            alpha.animateTo(0f, fadesAway)
            isThere = false
            alpha.snapTo(1f)
        }
    }
    if (!expanded && !isThere) return
    Popup(popupPositionProvider, onDismissRequest, properties) {
        Column(
            modifier = Modifier
                .width(IntrinsicSize.Max)
                .graphicsLayer { this.alpha = alpha.value }
                .reveal(opening),
            content = content,
        )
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
    LocalLookParts.current.dialogOpening(titleFoot)?.let { Modifier.reveal(it) } ?: Modifier

/** In a dialog: its window comes and goes as the look's do, or as Android's. */
@Composable
fun LookDialogWindow() {
    LocalLookParts.current.dialogWindow?.let { WindowOpens(it) }
}

/** In a dialog that is a sheet of its own: its window doesn't move, what it shows does. */
@Composable
fun SheetWindow() = WindowOpens(R.style.NeiroWindow)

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
