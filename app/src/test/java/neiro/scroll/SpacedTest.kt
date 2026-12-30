package neiro.scroll

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.milliseconds

class SpacedTest {

    @Test
    fun `the first comes at once, and the last of a way too`() = runTest {
        val frames = flow {
            repeat(10) {
                emit(Unit)
                delay(16.milliseconds)
            }
        }
        frames.spaced(100.milliseconds).map { testScheduler.currentTime }.toList() shouldContainExactly
            listOf(0L, 100L, 200L)
    }

    @Test
    fun `at rest nothing ticks`() = runTest {
        val scrolled = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val list = launch { scrolled.spaced(100.milliseconds).collect {} }
        // Would never end with a clock running
        advanceUntilIdle()
        testScheduler.currentTime shouldBe 0L
        list.cancel()
    }
}
