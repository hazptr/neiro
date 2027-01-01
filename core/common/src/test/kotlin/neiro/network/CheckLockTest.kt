package neiro.network

import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import okhttp3.Call
import okio.Timeout
import org.junit.jupiter.api.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class CheckLockTest {
    private val lock = CheckLock()

    @Volatile
    private var isCanceled = false

    private val request = mockk<Call> {
        every { timeout() } returns Timeout()
        every { isCanceled() } returns false
    }
    private val asksForCheck = mockk<Call> {
        every { timeout() } returns Timeout()
        every { isCanceled() } answers { isCanceled }
    }

    private val hasTurn = CountDownLatch(1)
    private var failure: Throwable? = null

    /** A check that waits for the requests under way. */
    private fun check() = thread {
        failure = runCatching { lock.alone(asksForCheck, onCanceled = {}) { hasTurn.countDown() } }.exceptionOrNull()
    }.also { while (it.state != Thread.State.TIMED_WAITING) Thread.onSpinWait() }

    @Test
    fun `a check gets its turn before requests that come later`() {
        val isIn = CountDownLatch(1)
        lock.shared(request) {
            val _ = check()
            val _ = thread { lock.shared(request) { isIn.countDown() } }
            isIn.await(1, TimeUnit.SECONDS) shouldBe false
        }
        hasTurn.await(20, TimeUnit.SECONDS) shouldBe true
        isIn.await(20, TimeUnit.SECONDS) shouldBe true
    }

    @Test
    fun `one canceled while it waits for its turn lets the others in`() {
        val isIn = CountDownLatch(1)
        lock.shared(request) {
            val check = check()
            val _ = thread { lock.shared(request) { isIn.countDown() } }
            isCanceled = true
            check.join()
            (failure is IOException) shouldBe true
            isIn.await(20, TimeUnit.SECONDS) shouldBe true
        }
        hasTurn.count shouldBe 1
    }
}
