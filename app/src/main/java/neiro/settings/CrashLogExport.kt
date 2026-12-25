package neiro.settings

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import eu.kanade.tachiyomi.util.CrashLogUtil
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.launch
import mihon.app.di.appGraph
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** Asks whether to save or share the crash logs, with [exception] in them; call the result to ask. */
@Composable
fun crashLogExport(exception: Throwable? = null): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val crashLogUtil = remember { context.appGraph.crashLogUtil }
    var asking by rememberSaveable { mutableStateOf(false) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) scope.launch { crashLogUtil.dumpLogs(exception, saveTo = uri) }
    }

    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text(text = stringResource(MR.strings.neiro_crash_logs)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        asking = false
                        scope.launch { crashLogUtil.dumpLogs(exception) }
                    },
                ) {
                    Text(text = stringResource(MR.strings.action_share))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        asking = false
                        try {
                            save.launch(CrashLogUtil.FILE_NAME)
                        } catch (_: ActivityNotFoundException) {
                            context.toast(MR.strings.file_picker_error)
                        }
                    },
                ) {
                    Text(text = stringResource(MR.strings.action_save))
                }
            },
        )
    }
    return { asking = true }
}
