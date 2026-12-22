package neiro.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import mihon.core.metro.metroGraph
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.roundedfilled.Pause
import tachiyomi.domain.category.model.Category
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.Badge
import tachiyomi.presentation.core.i18n.stringResource

/**
 * Each view's look ([ViewLook]) as it changes, the running library update's progress included; with [narrowed] (a
 * search or filter narrows the library list) without unread badges, which count the whole view. Call it in the
 * composable that draws the looks, so a change recomposes it directly.
 */
@Composable
internal fun rememberViewLooks(narrowed: Boolean = LocalLibraryNarrowed.current): ViewLookup {
    val context = LocalContext.current
    val looks by remember { context.metroGraph<LibraryMosaicsGraph>().libraryMosaics.looks }
        .collectAsStateWithLifecycle()
    val progress by LibraryUpdateProgress.progress.collectAsStateWithLifecycle()
    val viewLocks = remember { context.metroGraph<ViewLocksGraph>().viewLocks }
    val locks by remember { viewLocks.state }.collectAsStateWithLifecycle(viewLocks.current)
    return remember(looks, progress, locks, narrowed) { ViewLookup(looks, progress, locks, narrowed) }
}

/**
 * Whether a search or filter narrows the library list shown. View marks then show what is listed: pills the listed
 * count, and no unread badges, which count the whole view.
 */
internal val LocalLibraryNarrowed = compositionLocalOf { false }

/** Views' looks, by view. */
internal class ViewLookup(
    val looks: ViewLooks,
    private val progress: Map<Long, Float>,
    val locks: LockState,
    private val narrowed: Boolean = false,
) : (Category) -> ViewLook {
    override fun invoke(view: Category): ViewLook {
        val look = looks.of(view.id, progress).let { if (narrowed) it.copy(unread = 0) else it }
        return when {
            locks.isClosed(view.id) -> ViewLook(locked = true)
            locks.isLockable(view.id) -> look.copy(opened = locks.openedLock(view.id))
            else -> look
        }
    }
}

/** An unread count as a badge shows it: up to 999, then 999+. */
fun badgeText(count: Long): String = if (count > MAX_BADGE) "$MAX_BADGE+" else count.toString()

private const val MAX_BADGE = 999L

/** [look]'s unread badge, nothing at 0. */
@Composable
internal fun UnreadMark(look: ViewLook, modifier: Modifier = Modifier) {
    if (look.unread <= 0) return
    Badge(text = badgeText(look.unread), modifier = modifier, shape = MaterialTheme.shapes.extraSmall)
}

/**
 * [look]'s update state on a round [size] mark: a thin ring filling while the library update works through the view's
 * series, else a pause sign when the global update leaves it out, else nothing. [background] is the mark's disc, set
 * apart from what it sits on.
 */
@Composable
internal fun UpdateMark(
    look: ViewLook,
    size: Dp,
    modifier: Modifier = Modifier,
    background: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
) {
    val colors = MaterialTheme.colorScheme
    val progress = look.progress
    when {
        progress != null -> {
            val description = stringResource(MR.strings.neiro_view_updating)
            Box(
                modifier
                    .size(size)
                    .clip(CircleShape)
                    .background(colors.surfaceContainerHigh)
                    .semantics { contentDescription = description },
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(
                    progress = { progress.coerceAtLeast(0.04f) },
                    modifier = Modifier.size(size - 4.dp),
                    strokeWidth = 2.dp,
                    gapSize = 0.dp,
                    trackColor = colors.surfaceVariant,
                )
            }
        }
        look.paused -> Icon(
            MaterialSymbols.RoundedFilled.Pause,
            contentDescription = stringResource(MR.strings.neiro_view_paused),
            modifier = modifier
                .size(size)
                .clip(CircleShape)
                .background(background)
                .padding(size / 6),
            tint = colors.onSurfaceVariant,
        )
    }
}
