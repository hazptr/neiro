package neiro.app

import android.content.Context
import android.system.ErrnoException
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import eu.kanade.tachiyomi.util.system.isOnline
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** What an error says when it comes from having no connection. */
object OfflineErrors {

    /** "No Internet connection" for an [error] of a device that is offline, else null. */
    fun text(context: Context, error: Throwable): String? =
        if (isFromNetwork(error) && !context.isOnline()) context.stringResource(MR.strings.exception_offline) else null

    /** [text], else the [error]'s own. */
    fun message(context: Context, error: Throwable): String? = text(context, error) ?: error.message

    @Composable
    fun text(error: Throwable): String? = text(LocalContext.current, error)

    @Composable
    fun message(error: Throwable): String? = message(LocalContext.current, error)

    /** Whether [error] or what caused it may be a request without an answer. Not one of a file. */
    internal fun isFromNetwork(error: Throwable): Boolean = isUnreached(error) ||
        // Extensions pass a failed request on as a plain one
        causes(error).any { it.javaClass == IOException::class.java && it.cause !is ErrnoException }

    /** Whether [error] or what caused it says that a site can't be reached. */
    fun isUnreached(error: Throwable): Boolean = causes(error).any {
        it is UnknownHostException || it is SocketException || it is InterruptedIOException || it is SSLException
    }

    private fun causes(error: Throwable) = generateSequence(error) { it.cause }.take(MAX_CAUSES)

    private const val MAX_CAUSES = 10
}
