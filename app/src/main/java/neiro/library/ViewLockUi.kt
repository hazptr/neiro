package neiro.library

import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.fragment.app.FragmentActivity
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import mihon.core.metro.metroGraph
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.LockOpen
import mihon.icons.materialsymbols.roundedfilled.VisibilityOff
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.domain.category.model.Category
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/**
 * Opens locked views for the switchers: a view that isn't locked opens at once, a locked one once the device's lock
 * is passed; hidden views show once it is passed for them.
 */
@Stable
internal class ViewUnlocker(
    private val scope: CoroutineScope,
    private val context: Context,
    private val locks: ViewLocks,
) {
    /**
     * Runs [then] for [view], called [name]: at once when it isn't locked, else after unlocking it; not at all when
     * refused.
     */
    fun open(view: Category, name: String, then: () -> Unit) {
        if (!locks.current.isClosed(view.id)) return then()
        val activity = context.fragmentActivity() ?: return
        scope.launch {
            if (locks.unlock(activity, view.id, context.stringResource(MR.strings.unlock_app_title, name))) then()
        }
    }

    /** Holding [view]'s tile: All reveals ([reveal]), any other view opens ([open]), then [then] (its menu). */
    fun hold(view: Category, name: String, then: () -> Unit) {
        if (view.id == LibraryViews.ALL_ID) reveal(then) else open(view, name, then)
    }

    /**
     * Holding All: shows the hidden views after the device's lock is passed, while some are hidden; else, or when
     * refused, runs [otherwise] (All's menu).
     */
    fun reveal(otherwise: () -> Unit) {
        if (!locks.current.hasClosedHidden) return otherwise()
        val activity = context.fragmentActivity() ?: return otherwise()
        scope.launch {
            if (!locks.reveal(activity, context.stringResource(MR.strings.neiro_view_reveal))) otherwise()
        }
    }

    /** Neiro settings' way to the hidden views: shows them after the device's lock is passed, and says so. */
    fun revealFromSettings() {
        val activity = context.fragmentActivity() ?: return
        scope.launch {
            // Whether there are any is said only once the lock is passed
            val any = locks.current.hasClosedHidden
            if (!locks.reveal(activity, context.stringResource(MR.strings.neiro_view_reveal))) return@launch
            context.toast(if (any) MR.strings.neiro_views_revealed else MR.strings.neiro_views_none_hidden)
        }
    }

    /**
     * Sets [view]'s own lock to [lock] ([ViewLocks.change]): taking it off or weakening it asks for the device's lock
     * first, locking needs one.
     */
    fun change(view: Category, name: String, lock: ViewLock?) {
        val activity = context.fragmentActivity() ?: return
        scope.launch {
            val changed = locks.change(
                activity,
                view.id,
                lock,
                context.stringResource(MR.strings.unlock_app_title, name),
            )
            if (changed && lock == ViewLock.Hidden) context.toast(MR.strings.neiro_view_hidden_where)
        }
    }
}

@Composable
internal fun rememberViewUnlocker(): ViewUnlocker {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    return remember(context, scope) { ViewUnlocker(scope, context, context.metroGraph<ViewLocksGraph>().viewLocks) }
}

internal tailrec fun Context.fragmentActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> baseContext.fragmentActivity()
    else -> null
}

/** [look]'s open lock, as a small round [size] mark: an open padlock, or an eye for a hidden view shown. */
@Composable
internal fun OpenedMark(look: ViewLook, size: Dp, modifier: Modifier = Modifier) {
    val lock = look.opened ?: return
    val colors = MaterialTheme.colorScheme
    val (icon, label) = when (lock) {
        ViewLock.Hidden -> MaterialSymbols.RoundedFilled.VisibilityOff to MR.strings.neiro_view_hidden
        ViewLock.Locked -> MaterialSymbols.Rounded.LockOpen to MR.strings.neiro_view_lock
    }
    Icon(
        imageVector = icon,
        contentDescription = stringResource(label),
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(colors.surfaceContainerHigh)
            .padding(size / 6),
        tint = colors.onSurfaceVariant,
    )
}
