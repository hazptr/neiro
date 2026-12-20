package neiro.migration

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class PillTimingTest {

    private val resumed = MutableStateFlow(true)
    private val route = MutableStateFlow<Any>("series")
    private val dismissed = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    private fun TestScope.await(timeout: Long?) = async {
        PillTiming.await(timeout, resumed, route, dismissed) { testScheduler.currentTime }
    }

    @Test
    fun `a line with an action has no timeout, one without keeps the snackbar's or a longer accessible one`() {
        PillTiming.timeout(hasAction = true) { it * 3 } shouldBe null
        PillTiming.timeout(hasAction = false) { it } shouldBe PillTiming.SHOWN_MILLIS
        PillTiming.timeout(hasAction = false) { it * 3 } shouldBe PillTiming.SHOWN_MILLIS * 3
    }

    @Test
    fun `a line with an action stays until it's tapped or closed`() = runTest {
        val end = await(null)
        advanceTimeBy(10 * 60_000L)
        end.isCompleted shouldBe false
        dismissed.emit(Unit)
        runCurrent()
        end.await() shouldBe PillEnd.DISMISSED
    }

    @Test
    fun `a line with an action goes when its screen is left, not when the app goes to the background`() = runTest {
        val end = await(null)
        runCurrent()
        resumed.value = false
        route.value = "series"
        advanceTimeBy(60_000L)
        end.isCompleted shouldBe false
        route.value = "library"
        runCurrent()
        end.await() shouldBe PillEnd.NAVIGATED
    }

    @Test
    fun `a line without an action times out, its time running only while resumed, and ignores navigation`() = runTest {
        val end = await(4_000L)
        advanceTimeBy(1_000L)
        route.value = "library"
        resumed.value = false
        advanceTimeBy(60_000L)
        end.isCompleted shouldBe false
        resumed.value = true
        advanceTimeBy(2_900L)
        end.isCompleted shouldBe false
        advanceTimeBy(200L)
        end.await() shouldBe PillEnd.TIMEOUT
    }

    @Test
    fun `a line without an action can be closed early`() = runTest {
        val end = await(4_000L)
        runCurrent()
        dismissed.emit(Unit)
        runCurrent()
        end.await() shouldBe PillEnd.DISMISSED
    }
}
