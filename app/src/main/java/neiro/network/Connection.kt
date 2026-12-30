package neiro.network

import android.content.Context
import eu.kanade.tachiyomi.util.system.activeNetworkState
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
    val looks = changes.onStart { emit(Unit) }
    looks.first { isThere() }
    val _ = withTimeoutOrNull(USABLE_WITHIN) { looks.first { isUsable() } }
    return true
}

private val USABLE_WITHIN = 5.seconds
