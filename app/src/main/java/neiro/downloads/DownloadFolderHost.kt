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
import androidx.work.WorkInfo
import dev.zacsweers.metrox.viewmodel.metroViewModel
import eu.kanade.presentation.more.settings.screen.SettingsDataScreen
import eu.kanade.tachiyomi.data.library.LibraryUpdateWorker
import eu.kanade.tachiyomi.util.system.launchOrToast
import eu.kanade.tachiyomi.util.system.toast
import eu.kanade.tachiyomi.util.system.workManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import mihon.core.navigation.LocalNavigator
import neiro.app.OnIntent
import neiro.explorer.DownloadsExplorerRoute
import neiro.look.AlertDialog
import tachiyomi.core.common.preference.Preference
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** The storage location for a picker ([FolderRequest.picking]). */
@Composable
fun rememberPicking(): Preference<String> = metroViewModel<DownloadFolderViewModel>().picked

/**
 * The prompt for a folder when downloads start with the one picked gone ([FolderRequest.holdsBack]), when Local source is
 * opened without one, and from its
 * notification: Mihon's storage location picker, after which the queue starts. Turned down, the queue stays, paused,
 * and asks again when chapters join it or it is started.
 * Composed with the migration host by MainActivity.
 */
@Composable
fun DownloadFolderHost() {
    val viewModel = metroViewModel<DownloadFolderViewModel>()
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val asking by viewModel.asking.collectAsState()
    var picking by remember { mutableStateOf(false) }
    val picker = SettingsDataScreen.storageLocationPicker(viewModel.picked)

    DisposableEffect(lifecycle) {
        var front = false
        fun front(now: Boolean) {
            if (now != front) {
                front = now
                viewModel.front(now)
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
        if (has(QueueNotifications.EXTRA_PICK)) viewModel.pick()
        if (has(QueueNotifications.EXTRA_FAILED)) viewModel.showFailed()
        if (has(QueueNotifications.EXTRA_FREE_UP)) navigator.push(DownloadsExplorerRoute())
    }

    fun cancel() {
        if (viewModel.cancel()) context.toast(MR.strings.download_notifier_download_paused)
    }

    LaunchedEffect(Unit) { viewModel.freeQueue() }

    LaunchedEffect(lifecycle) {
        val isUpdating = context.workManager.getWorkInfosByTagFlow(LibraryUpdateWorker.TAG)
            .map { works -> works.any { it.state == WorkInfo.State.RUNNING } }
        viewModel.goOnInFront(lifecycle, isUpdating)
    }

    LaunchedEffect(asking, lifecycle) { if (asking) viewModel.awaitBack(lifecycle) }

    LaunchedEffect(Unit) { viewModel.askForMore() }

    // Back from the picker without a folder: its result comes before the screen is in front again
    LaunchedEffect(picking) {
        if (!picking) return@LaunchedEffect
        lifecycle.currentStateFlow.first { !it.isAtLeast(Lifecycle.State.RESUMED) }
        lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.RESUMED) }
        picking = false
        if (viewModel.asking.value) cancel()
    }

    val choosing by viewModel.choosing.collectAsState()
    LaunchedEffect(choosing) {
        val place = choosing ?: return@LaunchedEffect
        viewModel.chosen()
        picker.launchOrToast(context, place.start)
    }

    if (!asking || picking) return
    AlertDialog(
        onDismissRequest = ::cancel,
        title = {
            val isGone = remember { viewModel.isGone() }
            Text(stringResource(if (isGone) MR.strings.neiro_old_music_lost else MR.strings.no_location_set))
        },
        confirmButton = {
            TextButton(
                onClick = {
                    try {
                        picker.launch(viewModel.start())
                        picking = true
                    } catch (_: ActivityNotFoundException) {
                        context.toast(MR.strings.file_picker_error)
                        viewModel.cantPick()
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
