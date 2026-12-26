package neiro.undo

import android.content.Context
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR

/** Says [message] with Undo, in place of what the bar says now; returns whether it was tapped. */
suspend fun SnackbarHostState.offerUndo(
    context: Context,
    message: String,
    duration: SnackbarDuration = SnackbarDuration.Long,
): Boolean {
    currentSnackbarData?.dismiss()
    return showSnackbar(
        message = message,
        actionLabel = context.stringResource(MR.strings.neiro_action_undo),
        duration = duration,
    ) == SnackbarResult.ActionPerformed
}
