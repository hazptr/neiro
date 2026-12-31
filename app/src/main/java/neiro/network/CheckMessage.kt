package neiro.network

import android.app.Activity
import android.os.Build
import android.view.WindowManager.LayoutParams
import android.view.inspector.WindowInspector
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.network.interceptor.CloudflareChallenge
import kotlinx.coroutines.delay
import neiro.look.appLook
import neiro.messages.messagesOverThis
import neiro.setup.needLineHeight
import neiro.ui.ComesAndGoes
import neiro.ui.TOAST_WIDTH
import neiro.ui.Toast
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import kotlin.time.Duration.Companion.milliseconds

/** A line at the foot of any page about [check], which the page doesn't show itself. */
@Composable
internal fun CheckMessage(
    check: CloudflareChallenge?,
    onVerify: (CloudflareChallenge) -> Unit,
    onClose: (CloudflareChallenge) -> Unit,
) {
    val activity = LocalActivity.current
    val latestOnVerify by rememberUpdatedState(onVerify)
    LaunchedEffect(check, activity) {
        while (check != null && activity != null && check.asker?.isInBackground != true) {
            // The line can't be reached under a sheet or a dialog, like the one while the next chapter loads
            if (isCovered(activity)) latestOnVerify(check)
            delay(LOOKS_EVERY)
        }
    }
    val margin = appLook.margin
    Box(Modifier.fillMaxSize()) {
        ComesAndGoes(
            message = check,
            modifier = Modifier
                .then(messagesOverThis(check != null))
                .align(Alignment.BottomCenter)
                // Over the keyboard while searching
                .imePadding()
                .navigationBarsPadding()
                .padding(
                    start = margin,
                    end = margin,
                    bottom = LIFT + with(LocalDensity.current) { needLineHeight.intValue.toDp() },
                ),
        ) { shown ->
            Toast(
                message = AnnotatedString(stringResource(MR.strings.neiro_check_message, shown.host)),
                modifier = Modifier.widthIn(max = TOAST_WIDTH).semantics { liveRegion = LiveRegionMode.Polite },
                action = stringResource(MR.strings.neiro_check_verify),
                onAction = { onVerify(shown) },
                onClose = { onClose(shown) },
            )
        }
    }
}

/** Whether a dialog or a sheet that takes the touches lies over [activity]'s page. Before Android 10 there is no telling. */
private fun isCovered(activity: Activity): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
    return !activity.window.decorView.hasWindowFocus() &&
        WindowInspector.getGlobalWindowViews().any {
            it.hasWindowFocus() && (it.layoutParams as? LayoutParams)?.type == LayoutParams.TYPE_APPLICATION
        }
}

/** Room for the bottom bar or a page's floating button. */
private val LIFT = 80.dp
private val LOOKS_EVERY = 500.milliseconds
