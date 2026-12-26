package neiro.setup

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.tachiyomi.util.system.startActivityOrToast
import neiro.library.fragmentActivity
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

/** Runs what it's given; in a new install's setup the first time only after Android's question about notifications. */
@Composable
internal fun rememberNotificationsFirst(): (then: () -> Unit) -> Unit {
    val context = LocalContext.current
    val ask = remember { Setup.instance.askNotifications }
    var next by remember { mutableStateOf<(() -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        next?.invoke()
        next = null
    }
    return { then ->
        if (ask.get() && context.canAskNotifications()) {
            ask.set(false)
            next = then
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            then()
        }
    }
}

/** Turns notifications on, by Android's question or, where it no longer shows that, on its page. */
@Composable
fun notificationsPreference(): Preference.PreferenceItem.TextPreference {
    val context = LocalContext.current
    var isOn by remember { mutableStateOf(context.hasNotifications()) }
    LifecycleResumeEffect(Unit) {
        isOn = context.hasNotifications()
        onPauseOrDispose {}
    }
    var refusedOnce by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { isGiven ->
        isOn = context.hasNotifications()
        // Refused for good before, so nothing was asked
        if (!isGiven && !refusedOnce && !context.wasRefusedOnce()) context.openNotificationSettings()
    }
    return Preference.PreferenceItem.TextPreference(
        title = stringResource(MR.strings.neiro_notifications),
        subtitle = stringResource(if (isOn) MR.strings.on else MR.strings.off),
        onClick = {
            if (context.canAskNotifications()) {
                refusedOnce = context.wasRefusedOnce()
                launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                context.openNotificationSettings()
            }
        },
    )
}

private fun Context.hasNotifications() = NotificationManagerCompat.from(this).areNotificationsEnabled()

private fun Context.canAskNotifications() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED

/** Whether Android would ask a second, last time. */
private fun Context.wasRefusedOnce() =
    fragmentActivity()?.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS) == true

private fun Context.openNotificationSettings() = startActivityOrToast(
    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName),
)
