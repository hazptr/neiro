package neiro.downloads

import android.content.ActivityNotFoundException
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.work.WorkInfo
import eu.kanade.presentation.more.settings.screen.SettingsDataScreen
import eu.kanade.tachiyomi.data.library.LibraryUpdateWorker
import eu.kanade.tachiyomi.util.system.launchOrToast
import eu.kanade.tachiyomi.util.system.toast
import eu.kanade.tachiyomi.util.system.workManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import mihon.core.metro.metroGraph
import mihon.core.navigation.LocalNavigator
import neiro.app.OnIntent
import neiro.explorer.DownloadsExplorerRoute
import neiro.look.AlertDialog
import neiro.setup.Restore
import tachiyomi.core.common.preference.Preference
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** The storage location for a picker ([DownloadLocation.picking]). */
@Composable
fun rememberPicking(): Preference<String> = remember { DownloadLocation.picking() }

/**
 * The prompt for a folder when downloads start with the one picked gone ([DownloadLocation.holdsBack]), when Local source is
 * opened without one, and from its
 * notification: Mihon's storage location picker, after which the queue starts. Turned down, the queue stays, paused,
 * and asks again when chapters join it or it is started.
 * Composed with the migration host by MainActivity.
 */
@Composable
fun DownloadFolderHost() {
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val asking by DownloadLocation.asking.collectAsState()
    var picking by remember { mutableStateOf(false) }
    val picker = SettingsDataScreen.storageLocationPicker(rememberPicking())

    DisposableEffect(lifecycle) {
        var front = false
        fun front(now: Boolean) {
            if (now != front) {
                front = now
                DownloadLocation.shown(now)
                if (now) DownloadLocation.graph().ownDownloads.goOn()
            }
        }
        val observer = LifecycleEventObserver { _, _ ->
            front(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            front(false)
        }
    }

    // A notification's tap, on a cold start or into the open app
    OnIntent { intent ->
        fun has(extra: String) = intent.getBooleanExtra(extra, false).also { intent.removeExtra(extra) }
        if (has(DownloadLocation.EXTRA_PICK) && DownloadLocation.isGone()) DownloadLocation.ask()
        if (has(QueueNotifications.EXTRA_FAILED)) {
            context.metroGraph<QueueSightsGraph>().queueSights.failedAsked.value = true
        }
        if (has(QueueNotifications.EXTRA_FREE_UP)) navigator.push(DownloadsExplorerRoute())
    }

    fun cancel() {
        DownloadLocation.cancelled()
        if (DownloadLocation.isGone() && DownloadLocation.graph().downloadManager.queueState.value.isNotEmpty()) {
            context.toast(MR.strings.download_notifier_download_paused)
        }
    }

    LaunchedEffect(Unit) { DownloadLocation.graph().ownDownloads.freeQueue() }

    LaunchedEffect(lifecycle) {
        val graph = DownloadLocation.graph()
        val isUpdating = context.workManager.getWorkInfosByTagFlow(LibraryUpdateWorker.TAG)
            .map { works -> works.any { it.state == WorkInfo.State.RUNNING } }
        goOnInFront(lifecycle, graph.downloadPreferences.downloadOnlyOverWifi.changes(), isUpdating) {
            graph.downloadManager.goOn()
        }
    }

    // A card that was only out for a while
    LaunchedEffect(asking, lifecycle) {
        if (!asking || !withContext(Dispatchers.IO) { DownloadLocation.isGone() }) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            withContext(Dispatchers.IO) { DownloadLocation.awaitBack() }
        }
    }

    // Chapters queued while the queue waits for a folder: ask again. Mihon starts an empty queue itself, and what fills one
    // without that is the last session's, already turned down
    LaunchedEffect(Unit) {
        val downloads = DownloadLocation.graph().downloadManager
        var queued = downloads.queueState.value.size
        downloads.queueState.collect { queue ->
            if (queued in 1..<queue.size && !downloads.isDownloaderRunning.first() && DownloadLocation.isGone()) {
                DownloadLocation.ask()
            }
            queued = queue.size
        }
    }

    // Back from the picker without a folder: its result comes before the screen is in front again
    LaunchedEffect(picking) {
        if (!picking) return@LaunchedEffect
        lifecycle.currentStateFlow.first { !it.isAtLeast(Lifecycle.State.RESUMED) }
        lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.RESUMED) }
        picking = false
        if (DownloadLocation.asking.value) cancel()
    }

    val choosing by DownloadLocation.choosing.collectAsState()
    LaunchedEffect(choosing) {
        val place = choosing ?: return@LaunchedEffect
        DownloadLocation.chosen()
        picker.launchOrToast(context, place.start)
    }

    if (!asking || picking) return
    AlertDialog(
        onDismissRequest = ::cancel,
        title = {
            val isGone = remember { DownloadLocation.isGone() }
            Text(stringResource(if (isGone) MR.strings.neiro_old_music_lost else MR.strings.no_location_set))
        },
        confirmButton = {
            TextButton(
                onClick = {
                    try {
                        picker.launch(Restore.instance.startFolder())
                        picking = true
                    } catch (_: ActivityNotFoundException) {
                        context.toast(MR.strings.file_picker_error)
                        DownloadLocation.cancelled()
                    }
                },
            ) {
                Text(stringResource(MR.strings.onboarding_storage_action_select))
            }
        },
        dismissButton = {
            TextButton(onClick = ::cancel) {
                Text(stringResource(MR.strings.action_cancel))
            }
        },
    )
}

/**
 * Calls [goOn] each time the app comes to the front, for what was left when it was closed or a folder that is back, and
 * on [changes] of whether downloads are for Wi-Fi only, for a queue that waits for it. Not while the library
 * [is updated][isUpdating], at whose end the queue starts; the system can say so of an update that ended with the app,
 * for a moment after a start.
 */
internal suspend fun goOnInFront(
    lifecycle: Lifecycle,
    changes: Flow<Boolean>,
    isUpdating: Flow<Boolean>,
    goOn: suspend () -> Unit,
) = lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
    changes.collectLatest {
        val _ = isUpdating.first { !it }
        goOn()
    }
}
