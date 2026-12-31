package neiro.downloads

import kotlinx.coroutines.CancellationException
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat

/** What [block] comes to, or [fallback] when it fails, which is logged. */
internal inline fun <T> Any.guarded(fallback: T, block: () -> T): T = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    logcat(LogPriority.ERROR, e)
    fallback
}
