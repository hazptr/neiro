package neiro.updates

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.util.system.cancelNotification
import eu.kanade.tachiyomi.util.system.toast
import mihon.core.navigation.Navigator
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR

/** Ways to the updates screen from outside it. */
object UpdateNotices {

    private const val ACTION_FAILURES = "neiro.LIBRARY_UPDATE_FAILURES"

    /** Opens the updates screen from the update error notification. */
    fun failuresIntent(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            action = ACTION_FAILURES
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** Opens the updates screen when [intent] is [failuresIntent]'s; returns whether it is. */
    fun open(context: Context, intent: Intent, navigator: Navigator): Boolean {
        if (intent.action != ACTION_FAILURES) return false
        context.cancelNotification(Notifications.ID_LIBRARY_ERROR)
        navigator.popToRoot()
        navigator.push(LibraryUpdatesRoute)
        return true
    }

    private var said: Toast? = null

    /** Says how a library update goes, in place of what was said of it before. On the main thread. */
    fun say(context: Context, message: StringResource) {
        said?.cancel()
        said = context.toast(message)
    }

    /** The library's [message] when an update was running already, with a way to see it. One it starts shows over the tabs. */
    suspend fun alreadyRunning(
        host: SnackbarHostState,
        context: Context,
        message: StringResource,
        navigator: Navigator,
    ) {
        val result = host.showSnackbar(
            message = context.stringResource(message),
            actionLabel = context.stringResource(MR.strings.neiro_updates_view),
            // With an action it would stay
            duration = SnackbarDuration.Short,
        )
        if (result == SnackbarResult.ActionPerformed) navigator.push(LibraryUpdatesRoute)
    }
}
