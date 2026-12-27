package neiro.library

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.icerock.moko.resources.StringResource
import mihon.core.metro.metroGraph
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Lock
import mihon.icons.materialsymbols.rounded.LockOpen
import mihon.icons.materialsymbols.roundedfilled.Pause
import mihon.icons.materialsymbols.roundedfilled.VisibilityOff
import tachiyomi.domain.category.model.Category
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/**
 * Each view's look ([ViewLook]) as it changes, the running library update's progress included. Call it in the
 * composable that draws the looks, so a change recomposes it directly.
 */
@Composable
internal fun rememberViewLooks(): ViewLookup {
    val context = LocalContext.current
    val looks by remember { context.metroGraph<LibraryLooksGraph>().libraryLooks.looks }
        .collectAsStateWithLifecycle()
    val progress by LibraryUpdateProgress.progress.collectAsStateWithLifecycle()
    val viewLocks = remember { context.metroGraph<ViewLocksGraph>().viewLocks }
    val locks by remember { viewLocks.state }.collectAsStateWithLifecycle(viewLocks.current)
    return remember(looks, progress, locks) { ViewLookup(looks, progress, locks) }
}

/** How many unread chapters a view has, by its id ([LibraryLooks.unread]); 0 for one that is locked. */
@Composable
internal fun rememberUnread(looks: ViewLookup): (Category) -> Long {
    val context = LocalContext.current
    val unread by remember { context.metroGraph<LibraryLooksGraph>().libraryLooks.unread }
        .collectAsStateWithLifecycle()
    return { view -> if (looks.locks.isClosed(view.id)) 0 else unread[view.id] ?: 0 }
}

/** Views' looks, by view. */
internal class ViewLookup(
    val looks: ViewLooks,
    private val progress: Map<Long, Float>,
    val locks: LockState,
) : (Category) -> ViewLook {
    override fun invoke(view: Category): ViewLook {
        val look = looks.of(view.id, progress)
        return when {
            locks.isClosed(view.id) -> ViewLook(locked = true)
            view.id == LibraryViews.ALL_ID -> look.copy(opened = ViewLock.Locked.takeIf { locks.isAnyOpen })
            locks.isLockable(view.id) -> look.copy(opened = locks.openedLock(view.id))
            else -> look
        }
    }
}

/**
 * [look]'s padlock while it is locked and what the library update does with it, each mark with [modifier] and in the
 * [color] of what they stand on where it has one: a ring filling while the update works through the view's series, else
 * a pause sign when the global update leaves it out.
 */
@Composable
internal fun ViewMarks(look: ViewLook, modifier: Modifier, color: Color? = null) {
    val colors = MaterialTheme.colorScheme
    val progress = look.progress
    val disc = modifier.size(18.dp).clip(CircleShape).background(colors.surfaceContainerHigh)
    if (look.locked) {
        val tint = color ?: LocalContentColor.current.copy(alpha = 0.7f)
        Mark(MaterialSymbols.Rounded.Lock, MR.strings.neiro_view_locked, tint, modifier.size(16.dp))
    }
    if (progress != null) {
        val description = stringResource(MR.strings.neiro_view_updating)
        CircularProgressIndicator(
            progress = { progress.coerceAtLeast(0.04f) },
            modifier = disc.semantics { contentDescription = description }.padding(2.dp),
            strokeWidth = 2.dp,
            gapSize = 0.dp,
            trackColor = colors.surfaceVariant,
        )
    } else if (look.paused) {
        Mark(
            MaterialSymbols.RoundedFilled.Pause,
            MR.strings.neiro_view_paused,
            color ?: colors.onSurfaceVariant,
            modifier.size(18.dp).padding(3.dp),
        )
    }
}

/** How wide [OpenedMark] is, its touch included. */
internal val OPENED_MARK = 48.dp

/**
 * [view]'s lock while it is open, at its name's end: a padlock, or an eye for a hidden view shown. A tap closes it again,
 * that of All closes every one; [onHold] is what holding the name does. Only a sign while series are being selected: a
 * selection holds nothing out of sight. [modifier] says how high it is, [foot] is what the name has under it.
 */
@Composable
internal fun OpenedMark(
    view: Category,
    switcher: ViewSwitcher,
    onHold: () -> Unit,
    color: Color,
    modifier: Modifier,
    foot: Dp = 0.dp,
) {
    val isHidden = switcher.look(view).opened == ViewLock.Hidden
    val icon = if (isHidden) MaterialSymbols.RoundedFilled.VisibilityOff else MaterialSymbols.Rounded.LockOpen
    val isSign = LibraryChrome.isSelecting
    val says = when {
        isSign ->
            stringResource(if (isHidden) MR.strings.neiro_view_hidden else MR.strings.neiro_view_lock)
        view.id == LibraryViews.ALL_ID -> stringResource(MR.strings.neiro_view_lock_all)
        else -> "${stringResource(MR.strings.neiro_view_lock_again)}, ${viewName(view)}"
    }
    val tap = if (isSign) {
        Modifier
    } else {
        Modifier.combinedClickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = ripple(bounded = false, radius = 24.dp),
            role = Role.Button,
            onLongClick = onHold,
            onClick = { switcher.unlocker.close(view) },
        )
    }
    Box(modifier.width(OPENED_MARK).then(tap).padding(bottom = foot), contentAlignment = Alignment.Center) {
        Icon(
            imageVector = icon,
            contentDescription = says,
            modifier = Modifier.size(24.dp).background(color.copy(alpha = 0.14f), CircleShape).padding(4.dp),
            tint = color,
        )
    }
}

@Composable
private fun Mark(icon: ImageVector, label: StringResource, tint: Color, modifier: Modifier) =
    Icon(icon, contentDescription = stringResource(label), modifier = modifier, tint = tint)
