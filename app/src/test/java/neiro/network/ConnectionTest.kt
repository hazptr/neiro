package neiro.network

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class ConnectionTest {

    private val changes = MutableSharedFlow<Unit>()
    private var isThere = false
    private var isUsable = false

    private suspend fun awaitReturn() = awaitReturn(changes, ::isThere, ::isUsable)

    @Test
    fun `with a connection there is nothing to wait for`() = runTest {
        isThere = true
        awaitReturn() shouldBe false
    }

    @Test
    fun `without one it waits until the system reached the internet`() = runTest {
        val returned = async { awaitReturn() }
        runCurrent()
        changes.emit(Unit)
        isThere = true
        changes.emit(Unit)
        runCurrent()
        returned.isCompleted shouldBe false
        isUsable = true
        changes.emit(Unit)
        returned.await() shouldBe true
        currentTime shouldBe 0
    }

    @Test
    fun `one that is there but leads nowhere yet is waited for`() = runTest {
        isThere = true
        val usable = async { awaitUsable(changes, ::isThere, ::isUsable) }
        runCurrent()
        usable.isCompleted shouldBe false
        isUsable = true
        changes.emit(Unit)
        usable.await()
        currentTime shouldBe 0
    }

    @Test
    fun `a network the system can't tell about is tried all the same`() = runTest {
        val returned = async { awaitReturn() }
        runCurrent()
        isThere = true
        changes.emit(Unit)
        returned.await() shouldBe true
        currentTime shouldBe 5_000
    }
}
