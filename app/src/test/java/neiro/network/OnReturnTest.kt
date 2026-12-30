package neiro.network

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OnReturnTest {

    private val owner = object : LifecycleOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this)
    }
    private val isOnline = MutableStateFlow(false)
    private var tries = 0

    @BeforeEach
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    private fun test(block: () -> Unit) = runTest(UnconfinedTestDispatcher()) {
        owner.lifecycle.currentState = Lifecycle.State.RESUMED
        val job = launch {
            owner.lifecycle.onReturn({
                val wasGone = !isOnline.value
                val _ = isOnline.first { it }
                wasGone
            }, { isOnline.value }) { tries++ }
        }
        block()
        job.cancel()
    }

    @Test
    fun `it tries once when the connection is back`() = test {
        tries shouldBe 0
        isOnline.value = true
        tries shouldBe 1
        isOnline.value = false
        isOnline.value = true
        tries shouldBe 1
    }

    @Test
    fun `one that is gone again at once doesn't use up the try`() = runTest(UnconfinedTestDispatcher()) {
        owner.lifecycle.currentState = Lifecycle.State.RESUMED
        val returns = Channel<Boolean>()
        var isStillThere = false
        val job = launch { owner.lifecycle.onReturn({ returns.receive() }, { isStillThere }) { tries++ } }
        returns.send(true)
        tries shouldBe 0
        isStillThere = true
        returns.send(true)
        tries shouldBe 1
        job.cancel()
    }

    @Test
    fun `out of sight it doesn't, until it is seen again`() = test {
        owner.lifecycle.currentState = Lifecycle.State.STARTED
        isOnline.value = true
        tries shouldBe 0
        owner.lifecycle.currentState = Lifecycle.State.RESUMED
        tries shouldBe 1
    }
}
