package neiro.setup

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import neiro.downloads.DownloadLocation
import neiro.updates.UpdateRuns

/** Asks for notifications once, when the first library update, download or restore runs with the app open. */
@Composable
fun AskNotifications() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val ask = remember { Setup.instance.askNotifications }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        if (!ask.get()) return@LaunchedEffect
        val setup = Setup.instance
        // Setup shows its own
        val restoring = Restore.instance.running.map { it && setup.stage.filterNotNull().first() == SetupStage.DONE }
        val _ = combine(
            UpdateRuns.instance.running,
            DownloadLocation.graph().downloadManager.isDownloaderRunning,
            restoring,
            lifecycle.currentStateFlow,
        ) { updating, downloading, isRestoring, state ->
            (updating != null || downloading || isRestoring) && state.isAtLeast(Lifecycle.State.RESUMED)
        }.first { it }
        ask.set(false)
        launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}
