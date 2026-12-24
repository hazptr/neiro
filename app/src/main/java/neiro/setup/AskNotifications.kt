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
import kotlinx.coroutines.flow.first
import neiro.downloads.DownloadLocation
import neiro.updates.UpdateRuns

/** Asks for notifications once, when the first library update or download runs with the app open. */
@Composable
fun AskNotifications() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val ask = remember { Setup.instance.askNotifications }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        if (!ask.get()) return@LaunchedEffect
        val _ = combine(
            UpdateRuns.instance.running,
            DownloadLocation.graph().downloadManager.isDownloaderRunning,
            lifecycle.currentStateFlow,
        ) { updating, downloading, state ->
            (updating != null || downloading) && state.isAtLeast(Lifecycle.State.RESUMED)
        }.first { it }
        ask.set(false)
        launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}
