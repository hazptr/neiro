package neiro.flows

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import okhttp3.Interceptor
import okhttp3.Response
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.util.ReflectionHelpers.getField
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** Waits that hold a thread of a request: they last in the app's time, as all others do. */
internal object Waits {
    private val held = AtomicInteger()
    private val heldCoroutines = AtomicInteger()

    /** How many requests wait. */
    val count: Int get() = held.get()

    /** How many of them do so on a thread of a coroutine. */
    val coroutines: Int get() = heldCoroutines.get()

    fun pass(time: Duration) {
        val inCoroutine = if (Thread.currentThread().name.startsWith("DefaultDispatcher")) 1 else 0
        val isOver = CountDownLatch(1)
        // In this order, or the clock finds nothing to do for a moment
        Handler(Looper.getMainLooper()).postDelayed({
            held.decrementAndGet()
            heldCoroutines.addAndGet(-inCoroutine)
            isOver.countDown()
        }, time.inWholeMilliseconds)
        heldCoroutines.addAndGet(inCoroutine)
        held.incrementAndGet()
        isOver.await()
    }
}

/** Mihon's limit of requests per time, whose own waits are real ones. */
@Implements(className = "eu.kanade.tachiyomi.network.interceptor.RateLimitInterceptor", isInAndroidSdk = false)
class RateLimit {
    @RealObject
    private lateinit var real: Any

    /** When each was let through. */
    private val passed = ArrayDeque<Long>()

    @Implementation
    fun intercept(chain: Interceptor.Chain): Response {
        val now = SystemClock.uptimeMillis()
        val at = synchronized(passed) {
            val permits: Int = getField(real, "permits")
            val period: Long = getField(real, "rateLimitMillis")
            val first = if (passed.size < permits) now else maxOf(now, passed[passed.size - permits] + period)
            first.also(passed::add)
        }
        if (at > now) Waits.pass((at - now).milliseconds)
        return chain.proceed(chain.request())
    }
}
