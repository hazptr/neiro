package neiro.network

import android.system.ErrnoException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** A site has a check for the user to pass, and doesn't answer the app until then. Whatever he has there stays good. */
class CheckNeeded(message: String) : IOException(message)

/** Which errors come from the network. */
object NetworkErrors {

    /** Whether [error] or what caused it may be a request without an answer. Not one of a file. */
    fun isFromNetwork(error: Throwable): Boolean = isUnreached(error) ||
        // Extensions pass a failed request on as a plain one
        causes(error).any { it.javaClass == IOException::class.java && it.cause !is ErrnoException }

    /** Whether [error] or what caused it says that a site can't be reached. */
    fun isUnreached(error: Throwable): Boolean = causes(error).any {
        it is UnknownHostException || it is SocketException || it is InterruptedIOException || it is SSLException ||
            it is CheckNeeded
    }

    private fun causes(error: Throwable) = generateSequence(error) { it.cause }.take(MAX_CAUSES)

    private const val MAX_CAUSES = 10
}
