package neiro.migration

import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import dev.zacsweers.metrox.viewmodel.metroViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import mihon.feature.migration.dialog.MigrateDialogViewModel
import tachiyomi.domain.manga.model.Manga
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * Marks a migration started from the migrate dialog in its coroutine context, so the download review can cancel it
 * back to the dialog's screen. Kept on the screen's dialog view model: it survives a recreated activity and is
 * cancelled when the screen goes away.
 */
class MigrateDialogRun internal constructor() : AbstractCoroutineContextElement(Key), AutoCloseable {
    companion object Key : CoroutineContext.Key<MigrateDialogRun>

    internal val job = SupervisorJob()
    internal val cancels = Channel<Unit>(Channel.CONFLATED)

    /** The shown dialog's completion and the migration it shows; null while it is recreated. Main thread only. */
    internal var onComplete: (() -> Unit)? = null
    internal var shown: Pair<Long, Long>? = null

    /**
     * The old and new entry of a migration that finished while no dialog was shown; the recreated dialog of that
     * migration completes for it, any other one drops it. Main thread only.
     */
    internal var completedMeanwhile: Pair<Long, Long>? = null

    /** The user cancelled the migration from the review. */
    internal fun cancelled() {
        cancels.trySend(Unit)
    }

    /**
     * Called on the main thread when the migration of [ids] (old and new entry) ends: completes the dialog shown now
     * if it shows that migration, or the next one that does.
     */
    internal fun complete(ids: Pair<Long, Long>) {
        val callback = onComplete
        when {
            callback == null -> completedMeanwhile = ids
            shown == ids -> callback()
        }
    }

    override fun close() {
        job.cancel()
    }
}

/** The migrate dialog's scope. Unlike the composition's own, it outlives a recreated activity. */
class MigrateDialogScope internal constructor(internal val run: MigrateDialogRun) : CoroutineScope {
    override val coroutineContext: CoroutineContext = run.job + Dispatchers.Main.immediate + run

    /** A migration this dialog started is running, possibly started before the dialog was recreated. */
    val isMigrating: Boolean
        get() = run.job.children.any { it.isActive }
}

private const val RUN_KEY = "neiro.migration.MigrateDialogRun"

/**
 * A scope for the migrate dialog's migration that survives a configuration change, so a migration waiting on the
 * download review isn't cancelled by a rotation, and is cancelled like the composition's scope otherwise (the
 * dialog or its screen goes away). Also returns the completion to call when a migration ends: the [onComplete] of the
 * dialog shown at that time for the same migration ([current] to [target]), so one started before a rotation
 * completes the recreated dialog. A migration cancelled from the review calls [onDismissRequest].
 */
@Composable
fun rememberMigrationScope(
    current: Manga,
    target: Manga,
    onComplete: () -> Unit,
    onDismissRequest: () -> Unit,
): Pair<MigrateDialogScope, () -> Unit> {
    // The dialog's own view model (same store and key), so the run ends with the screen
    val viewModel = metroViewModel<MigrateDialogViewModel>()
    val scope = remember(viewModel) {
        val run = viewModel.getCloseable<MigrateDialogRun>(RUN_KEY)
            ?: MigrateDialogRun().also { viewModel.addCloseable(RUN_KEY, it) }
        MigrateDialogScope(run)
    }
    val activity = LocalActivity.current
    val latestOnDismiss by rememberUpdatedState(onDismissRequest)
    val ids = current.id to target.id
    SideEffect {
        scope.run.onComplete = onComplete
        scope.run.shown = ids
        val completed = scope.run.completedMeanwhile
        if (completed != null) {
            scope.run.completedMeanwhile = null
            if (completed == ids) onComplete()
        }
    }
    LaunchedEffect(scope) {
        while (true) {
            scope.run.cancels.receive()
            latestOnDismiss()
        }
    }
    DisposableEffect(scope) {
        onDispose {
            scope.run.onComplete = null
            scope.run.shown = null
            if (activity?.isChangingConfigurations != true) {
                scope.run.completedMeanwhile = null
                scope.run.job.cancelChildren()
            }
        }
    }
    return scope to remember(scope, ids) { { scope.run.complete(ids) } }
}
