package neiro.network

import okhttp3.Call
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.Lock
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * The requests to a site share it, and the one that sees to the site's check has it alone. Those that wait for that one
 * may wait as long as the user takes, and go once they are canceled.
 */
internal class CheckLock {
    private val lock = ReentrantReadWriteLock()
    private val waiting = ConcurrentHashMap.newKeySet<Call>()

    inline fun <T> shared(call: Call, block: () -> T): T {
        lock.readLock().awaitTurn(call)
        try {
            return block()
        } finally {
            lock.readLock().unlock()
        }
    }

    inline fun <T> alone(call: Call, onCanceled: () -> Unit, block: () -> T): T {
        // A request made on the way of another to the same site, as for a token, would wait for that one
        val shares = if (lock.isWriteLockedByCurrentThread) 0 else lock.readHoldCount
        repeat(shares) { lock.readLock().unlock() }
        try {
            lock.writeLock().awaitTurn(call)
        } catch (e: Exception) {
            onCanceled()
            repeat(shares) { lock.readLock().lock() }
            throw e
        }
        return try {
            block()
        } finally {
            repeat(shares) { lock.readLock().lock() }
            lock.writeLock().unlock()
        }
    }

    private fun Lock.awaitTurn(call: Call) {
        waiting += call
        try {
            call.withoutLimit {
                while (!tryLock(LOOKS_EVERY_MS, TimeUnit.MILLISECONDS)) {
                    if (call.isCanceled()) throw IOException("Canceled")
                }
            }
        } finally {
            waiting -= call
        }
    }

    /**
     * Whether the check that [call] sees to is still wanted. One of the background is the site's, not that call's: the
     * covers that scroll in wait for it as the first one did, and get their turn a moment after that one is canceled.
     */
    inner class Wanted(private val call: Call) : () -> Boolean {
        private val isInBackground = AsksUser.of(call)?.isInBackground == true

        @Volatile
        private var lastWanted = TimeSource.Monotonic.markNow()

        override fun invoke(): Boolean {
            if (!isInBackground) return !call.isCanceled()
            if (!call.isCanceled() || waiting.any { !it.isCanceled() }) lastWanted = TimeSource.Monotonic.markNow()
            return lastWanted.elapsedNow() < NEXT_WITHIN
        }
    }

    private companion object {
        val NEXT_WITHIN = 2.seconds
    }
}
