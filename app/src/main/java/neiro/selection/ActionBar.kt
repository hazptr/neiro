package neiro.selection

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.components.DownloadDropdownMenu
import eu.kanade.presentation.components.DropdownMenu
import eu.kanade.presentation.components.DropdownMenuItem
import eu.kanade.presentation.manga.DownloadAction
import kotlinx.coroutines.delay
import mihon.icons.custommaterialsymbols.CustomMaterialSymbols
import mihon.icons.custommaterialsymbols.rounded.DonePrevious
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.Label
import mihon.icons.materialsymbols.rounded.BookmarkAdd
import mihon.icons.materialsymbols.rounded.BookmarkRemove
import mihon.icons.materialsymbols.rounded.Delete
import mihon.icons.materialsymbols.rounded.DoneAll
import mihon.icons.materialsymbols.rounded.Download
import mihon.icons.materialsymbols.rounded.Edit
import mihon.icons.materialsymbols.rounded.MoreVert
import mihon.icons.materialsymbols.rounded.RemoveDone
import mihon.icons.materialsymbols.rounded.SwapCalls
import mihon.icons.materialsymbols.rounded.Sync
import neiro.look.ActionStyle
import neiro.look.LookIcon
import neiro.look.appLook
import neiro.look.lookColors
import neiro.look.lookIcon
import neiro.look.lookMotion
import neiro.updates.Unusable
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.DISABLED_ALPHA
import tachiyomi.presentation.core.i18n.stringResource
import kotlin.time.Duration.Companion.seconds

/** Something to do with what is picked; its [menu] opens at it, and is closed by what it is given. */
@Immutable
private class PickAction(
    val title: String,
    val icon: ImageVector,
    val onClick: () -> Unit = {},
    val menu: (@Composable (isOpen: Boolean, close: () -> Unit) -> Unit)? = null,
)

/** In place of Mihon's bar for picked chapters, while [isOn]; true. */
@Composable
fun chapterActions(
    isOn: Boolean,
    modifier: Modifier,
    onBookmark: (() -> Unit)?,
    onRemoveBookmark: (() -> Unit)?,
    onRead: (() -> Unit)?,
    onUnread: (() -> Unit)?,
    onReadPrevious: (() -> Unit)?,
    onDownload: (() -> Unit)?,
    onDelete: (() -> Unit)?,
): Boolean {
    val symbols = MaterialSymbols.Rounded
    val actions = if (!isOn) {
        null
    } else {
        listOfNotNull(
            onBookmark?.let { PickAction(stringResource(MR.strings.action_bookmark), symbols.BookmarkAdd, it) },
            onRemoveBookmark?.let {
                PickAction(stringResource(MR.strings.action_remove_bookmark), symbols.BookmarkRemove, it)
            },
            onRead?.let { PickAction(stringResource(MR.strings.action_mark_as_read), symbols.DoneAll, it) },
            onUnread?.let { PickAction(stringResource(MR.strings.action_mark_as_unread), symbols.RemoveDone, it) },
            onReadPrevious?.let {
                PickAction(
                    stringResource(MR.strings.action_mark_previous_as_read),
                    CustomMaterialSymbols.Rounded.DonePrevious,
                    it,
                )
            },
            onDownload?.let { PickAction(stringResource(MR.strings.action_download), downloadIcon(), it) },
            onDelete?.let { PickAction(stringResource(MR.strings.action_delete), symbols.Delete, it) },
        )
    }
    ActionBar(actions, modifier)
    return true
}

/** In place of Mihon's bar for picked series, while [isOn]; true. */
@Composable
fun seriesActions(
    isOn: Boolean,
    modifier: Modifier,
    onCategories: () -> Unit,
    onRead: () -> Unit,
    onUnread: () -> Unit,
    onDownload: ((DownloadAction) -> Unit)?,
    onDelete: () -> Unit,
    onMigrate: () -> Unit,
    onEdit: () -> Unit,
    onTrack: (() -> Unit)?,
): Boolean {
    val symbols = MaterialSymbols.Rounded
    val actions = if (!isOn) {
        null
    } else {
        val migrate = PickAction(stringResource(MR.strings.migrate), symbols.SwapCalls, onMigrate)
        val delete = PickAction(stringResource(MR.strings.action_delete), symbols.Delete, onDelete)
        val track = onTrack?.let { PickAction(stringResource(MR.strings.action_track), symbols.Sync, it) }
        val edit = PickAction(stringResource(MR.strings.neiro_edit_details), symbols.Edit, onEdit)
        listOf(
            PickAction(
                stringResource(MR.strings.action_move_category),
                MaterialSymbols.AutoMirroredRounded.Label,
                onCategories,
            ),
            PickAction(stringResource(MR.strings.action_mark_as_read), symbols.DoneAll, onRead),
            PickAction(stringResource(MR.strings.action_mark_as_unread), symbols.RemoveDone, onUnread),
        ) + if (onDownload == null) {
            listOfNotNull(track, edit, migrate, delete)
        } else {
            listOf(
                PickAction(
                    title = stringResource(MR.strings.action_download),
                    icon = downloadIcon(),
                    menu = { isOpen, close ->
                        DownloadDropdownMenu(
                            expanded = isOpen,
                            onDismissRequest = close,
                            onDownloadClicked = onDownload,
                            offset = DpOffset.Zero,
                        )
                    },
                ),
                PickAction(
                    title = stringResource(MR.strings.label_more),
                    icon = symbols.MoreVert,
                    menu = { isOpen, close ->
                        DropdownMenu(isOpen, close, offset = DpOffset.Zero) {
                            listOfNotNull(track, edit, migrate, delete).forEach {
                                DropdownMenuItem(
                                    text = { Text(it.title) },
                                    onClick = {
                                        close()
                                        it.onClick()
                                    },
                                    icon = it.icon,
                                )
                            }
                        }
                    },
                ),
            )
        }
    }
    ActionBar(actions, modifier)
    return true
}

@Composable
private fun downloadIcon() = lookIcon(LookIcon.DOWNLOAD, MaterialSymbols.Rounded.Download)

@Composable
private fun ActionBar(actions: List<PickAction>?, modifier: Modifier) =
    ActionGround(actions?.takeIf { it.isNotEmpty() }, modifier) { shown, tabs ->
        val look = appLook
        val style = look.actionStyle
        val place = when {
            tabs == null -> Modifier.padding(top = style.top, bottom = style.foot).height(style.height)

            tabs.style.floats -> Modifier.padding(start = look.margin, end = look.margin, bottom = look.margin)
                .fillMaxHeight()

            else -> Modifier.padding(horizontal = tabs.style.margin, vertical = tabs.style.padding).fillMaxHeight()
        }
        // The one held says its name for a moment
        var named by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(named) {
            if (named == null) return@LaunchedEffect
            delay(1.seconds)
            named = null
        }
        Row(
            place
                .fillMaxWidth()
                .wrapContentWidth()
                .widthIn(max = if (tabs?.style?.floats == true) tabs.style.maxWidth else ActionStyle.MAX_WIDTH)
                .fillMaxWidth()
                .then(look.actionTrack(shown.size, floats = tabs?.style?.floats == true))
                .padding(horizontal = ActionStyle.SIDE),
        ) {
            shown.forEachIndexed { index, action ->
                key(action.title) {
                    Action(action, index, shown.size, action.title == named) { named = action.title }
                }
            }
        }
    }

@Composable
private fun RowScope.Action(action: PickAction, index: Int, count: Int, isNamed: Boolean, onHold: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    var isOpen by remember { mutableStateOf(false) }
    val isUsable = action.onClick !== Unusable
    val ink = lookColors.ink
    val style = appLook.actionStyle
    val named = animateFloatAsState(if (isNamed) 1f else 0f, lookMotion.swap, label = "name")
    Box(
        modifier = Modifier
            .weight(1f)
            .fillMaxHeight()
            .combinedClickable(
                interactionSource = null,
                indication = ripple(bounded = false),
                enabled = isUsable,
                role = Role.Button,
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onHold()
                },
                onClick = { if (action.menu == null) action.onClick() else isOpen = true },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = action.icon,
            contentDescription = action.title,
            tint = ink.copy(alpha = if (isUsable) 1f else DISABLED_ALPHA),
            modifier = Modifier.graphicsLayer { translationY = -NAMED_UP.toPx() * named.value }.size(24.dp),
        )
        if (isNamed || named.value > 0f) {
            Text(
                text = action.title,
                modifier = Modifier
                    .inRow(index, count)
                    .graphicsLayer {
                        translationY = NAME_DOWN.toPx()
                        alpha = named.value
                    }
                    .drawBehind { drawRect(style.ground) }
                    .padding(horizontal = 4.dp)
                    .clearAndSetSemantics {},
                color = ink,
                style = style.name,
                maxLines = 1,
                softWrap = false,
            )
        }
        action.menu?.invoke(isOpen) { isOpen = false }
    }
}

/** As wide as it is and in the middle of its place, the [index]th of [count], but never out of the row. */
private fun Modifier.inRow(index: Int, count: Int): Modifier = layout { measurable, constraints ->
    val place = constraints.maxWidth
    val name = measurable.measure(Constraints(maxWidth = place * count))
    val before = place * if (layoutDirection == LayoutDirection.Ltr) index else count - 1 - index
    val at = (before + (place - name.width) / 2).coerceIn(0, (place * count - name.width).coerceAtLeast(0))
    layout(place, name.height) { name.place(at - before, 0) }
}

private val NAMED_UP = 8.dp
private val NAME_DOWN = 14.dp
