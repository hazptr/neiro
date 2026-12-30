package neiro.look

import androidx.compose.runtime.MonotonicFrameClock
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class TabFillTest {
    private val frames = Channel<Unit>(Channel.UNLIMITED)
    private val clock = object : MonotonicFrameClock {
        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
            frames.receive()
            return onFrame(0)
        }
    }

    @Test
    fun `left halfway, it goes on when it is seen again`() = runTest {
        val fill = TabFill(isIn = false)
        val first = launch(clock, CoroutineStart.UNDISPATCHED) { fill.run() }
        frames.send(Unit)
        testScheduler.advanceUntilIdle()
        first.cancel()
        fill.isBuilt shouldBe true
        fill.isWhole shouldBe false

        val second = launch(clock) { fill.run() }
        frames.send(Unit)
        second.join()
        fill.isWhole shouldBe true
    }

    @Test
    fun `dropped, it is built anew`() = runTest {
        val fill = TabFill(isIn = true)
        fill.run()
        fill.isWhole shouldBe true
        fill.drop()
        fill.isBuilt shouldBe false
        fill.isWhole shouldBe false
        repeat(2) { frames.send(Unit) }
        launch(clock) { fill.run() }.join()
        fill.isWhole shouldBe true
    }
}
