package neiro.app

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import eu.kanade.tachiyomi.util.system.isOnline
import neiro.network.NetworkErrors
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR

/** What an error says when it comes from having no connection. */
object OfflineErrors {

    /** "No Internet connection" for an [error] of a device that is offline, else null. */
    fun text(context: Context, error: Throwable): String? {
        if (!NetworkErrors.isFromNetwork(error) || context.isOnline()) return null
        return context.stringResource(MR.strings.exception_offline)
    }

    /** [text], else the [error]'s own. */
    fun message(context: Context, error: Throwable): String? = text(context, error) ?: error.message

    @Composable
    fun text(error: Throwable): String? = text(LocalContext.current, error)

    @Composable
    fun message(error: Throwable): String? = message(LocalContext.current, error)
}
