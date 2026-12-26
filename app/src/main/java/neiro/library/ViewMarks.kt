package neiro.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
            locks.isLockable(view.id) -> look.copy(opened = locks.openedLock(view.id))
            else -> look
        }
    }
}

/**
 * [look]'s lock and what the library update does with it, each mark with [modifier] and in the [color] of what they
 * stand on where it has one: a padlock, or an open one (an eye for a hidden view shown); a ring filling while the
 * update works through the view's series, else a pause sign when the global update leaves it out.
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
    when (look.opened) {
        ViewLock.Hidden -> Mark(
            MaterialSymbols.RoundedFilled.VisibilityOff,
            MR.strings.neiro_view_hidden,
            colors.onSurfaceVariant,
            disc.padding(3.dp),
        )
        ViewLock.Locked -> Mark(
            MaterialSymbols.Rounded.LockOpen,
            MR.strings.neiro_view_lock,
            colors.onSurfaceVariant,
            disc.padding(3.dp),
        )
        null -> Unit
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

@Composable
private fun Mark(icon: ImageVector, label: StringResource, tint: Color, modifier: Modifier) =
    Icon(icon, contentDescription = stringResource(label), modifier = modifier, tint = tint)
