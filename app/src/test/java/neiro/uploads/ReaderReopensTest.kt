package neiro.uploads

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class ReaderReopensTest {

    @Test
    fun `the source comes while he waits at the chapter that failed`() = runTest {
        val isHere = MutableStateFlow(false)
        val reopens = ReaderReopens()
        reopens.sees(5, true)
        val opened = async { reopens.await(isHere) }
        runCurrent()
        opened.isCompleted shouldBe false
        isHere.value = true
        opened.await() shouldBe 5
    }

    @Test
    fun `it comes while he reads another one, which he goes on with until he is at the failed one`() = runTest {
        val isHere = MutableStateFlow(false)
        val reopens = ReaderReopens()
        val opened = async { reopens.await(isHere) }
        reopens.sees(5, true)
        reopens.sees(5, false)
        runCurrent()
        isHere.value = true
        runCurrent()
        opened.isCompleted shouldBe false
        // Of two that failed, the one left last doesn't take away the one he is at
        reopens.sees(3, true)
        reopens.sees(5, false)
        opened.await() shouldBe 3
    }
}
