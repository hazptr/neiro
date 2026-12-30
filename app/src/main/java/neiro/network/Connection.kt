package neiro.network

import android.content.Context
import eu.kanade.tachiyomi.util.system.activeNetworkState
import eu.kanade.tachiyomi.util.system.connectivityManager
import eu.kanade.tachiyomi.util.system.isOnline
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/**
 * For what failed and is to be tried again when there is a connection: false at once if there is one, as it isn't to
 * blame then. Else true, once it is back. Only as long as the app runs; what has to outlive it is WorkManager's.
 */
suspend fun Context.awaitReturn(): Boolean = awaitReturn(networkChanges(), ::isOnline) {
    activeNetworkState().isOnline
}

/** [isThere]: a network. [isUsable]: the system has reached the internet with it, which it can't tell on every one. */
internal suspend fun awaitReturn(changes: Flow<Unit>, isThere: () -> Boolean, isUsable: () -> Boolean): Boolean {
    if (isThere()) return false
    awaitUsable(changes, isThere, isUsable)
    return true
}

/** Until there is a connection that leads somewhere, as far as the system can tell. */
suspend fun Context.awaitUsable() = awaitUsable(networkChanges(), ::isOnline) { activeNetworkState().isOnline }

internal suspend fun awaitUsable(changes: Flow<Unit>, isThere: () -> Boolean, isUsable: () -> Boolean) {
    val looks = changes.onStart { emit(Unit) }
    looks.first { isThere() }
    val _ = withTimeoutOrNull(USABLE_WITHIN) { looks.first { isUsable() } }
}

/** The connection a request begins on, to tell what is to blame when it fails. */
class Connection(private val context: Context) {
    private val network = context.connectivityManager.activeNetwork

    /**
     * Whether it is gone since, also when there is another by now: off and on again, a request is still lost. Else the site
     * is to blame, and asking again by itself would only be a loop.
     */
    fun isLost(): Boolean = !context.isOnline() || context.connectivityManager.activeNetwork != network
}

private val USABLE_WITHIN = 5.seconds
