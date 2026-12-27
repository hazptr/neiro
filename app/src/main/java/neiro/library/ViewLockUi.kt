package neiro.library

import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import mihon.core.metro.metroGraph
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.domain.category.model.Category
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.CheckboxItem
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

    /** Closes [view] again; All closes every one. */
    fun close(view: Category) = if (view.id == LibraryViews.ALL_ID) locks.relock() else locks.close(view.id)

    /** Holding [view]: All reveals ([reveal]), any other view opens ([open]), then [then] (its menu). */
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

    /**
     * Holding Library: as holding All ([reveal]) while the library lists a single view ([listed] of them), else [sheet]
     * at once.
     */
    fun holdLibrary(listed: suspend () -> Int = LibraryViews.instance::listedNow, sheet: () -> Unit) {
        if (!locks.current.hasClosedHidden) return sheet()
        scope.launch { if (listed() == 1) reveal(sheet) else sheet() }
    }

    /**
     * Shows the hidden views after the device's lock is passed, then says [shown]; or hides them again, at once.
     * Whether there are any is said only once the lock is passed.
     */
    fun showHidden(show: Boolean, shown: StringResource? = null) {
        if (!show) return locks.hide()
        val activity = context.fragmentActivity() ?: return
        scope.launch {
            if (!locks.reveal(activity, context.stringResource(MR.strings.neiro_view_reveal))) return@launch
            val says = if (locks.current.showsHidden) shown else MR.strings.neiro_views_none_hidden
            says?.let { context.toast(it) }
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
            if (changed && lock == ViewLock.Hidden) {
                val filter = context.stringResource(MR.strings.action_filter)
                val display = context.stringResource(MR.strings.action_display)
                context.toast(context.stringResource(MR.strings.neiro_view_hidden_show, filter, display))
            }
        }
    }
}

@Composable
internal fun rememberViewUnlocker(): ViewUnlocker {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    return remember(context, scope) { ViewUnlocker(scope, context, context.metroGraph<ViewLocksGraph>().viewLocks) }
}

/** Whether the hidden views show now. */
@Composable
internal fun showsHidden(): Boolean {
    val context = LocalContext.current
    val locks = remember { context.metroGraph<ViewLocksGraph>().viewLocks }
    return remember { locks.state }.collectAsStateWithLifecycle(locks.current).value.showsHidden
}

/** "Show hidden", where the library's display is set: there for everybody, so seeing it tells nothing. */
@Composable
fun ShowHiddenItem() {
    val unlocker = rememberViewUnlocker()
    val isOn = showsHidden()
    val label = stringResource(MR.strings.neiro_view_show_hidden)
    val toggle = { unlocker.showHidden(!isOn) }
    // Mihon's row doesn't say whether it is ticked
    val says = Modifier.clearAndSetSemantics {
        contentDescription = label
        role = Role.Checkbox
        toggleableState = ToggleableState(isOn)
        onClick {
            toggle()
            true
        }
    }
    Box(says) { CheckboxItem(label = label, checked = isOn, onClick = toggle) }
}

internal tailrec fun Context.fragmentActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> baseContext.fragmentActivity()
    else -> null
}
