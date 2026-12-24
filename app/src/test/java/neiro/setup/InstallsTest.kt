package neiro.setup

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import neiro.series.FakeSharedPreferences
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.AndroidPreferenceStore

class InstallsTest {

    private val wanted = AndroidPreferenceStore(FakeSharedPreferences()).getString("wanted", "")
    private var isGiven = false
    private var opened = 0

    private fun permission(asks: Boolean = true, answer: suspend () -> Boolean = { true }) =
        InstallPermission(wanted, asks = { asks }, isGiven = { isGiven }) {
            opened++
            isGiven = answer()
        }

    @Test
    fun `asks only an installer that needs it, until it is given`() = runTest {
        permission(asks = false).await(listOf(1)) shouldBe true
        opened shouldBe 0
        permission { false }.await(listOf(1)) shouldBe false
        permission { true }.await(listOf(1)) shouldBe true
        permission().await(listOf(1)) shouldBe true
        opened shouldBe 2
    }

    @Test
    fun `ended while it asked, it goes on once`() = runTest {
        val never = CompletableDeferred<Boolean>()
        val before = permission { never.await() }
        val job = launch { val _ = before.await(listOf(3, 1)) }
        runCurrent()
        // Still asking
        before.leftOver() shouldBe emptyList()
        isGiven = true
        permission().leftOver() shouldBe listOf(3L, 1L)
        permission().leftOver() shouldBe emptyList()
        job.cancel()
    }

    @Test
    fun `one question after the other, and what follows holds up none`() = runTest {
        val answers = List(3) { CompletableDeferred<Boolean>() }
        val arrives = CompletableDeferred<Unit>()
        val asked = mutableListOf<Int>()
        val ended = mutableListOf<Pair<Int, Boolean>>()
        val job = launch {
            listOf(0, 1, 2).inTurn(
                atOnce = 1,
                act = {
                    asked += it
                    answers[it].await()
                },
                then = { item, yes ->
                    if (yes) arrives.await()
                    ended += item to yes
                },
            )
        }
        runCurrent()
        asked shouldBe listOf(0)
        answers[0].complete(true)
        runCurrent()
        asked shouldBe listOf(0, 1)
        answers[1].complete(false)
        runCurrent()
        asked shouldBe listOf(0, 1, 2)
        ended shouldBe listOf(1 to false)
        answers[2].complete(true)
        arrives.complete(Unit)
        job.join()
        ended.toSet() shouldBe setOf(1 to false, 0 to true, 2 to true)
    }
}
