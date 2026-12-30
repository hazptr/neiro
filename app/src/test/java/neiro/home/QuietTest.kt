package neiro.home

import eu.kanade.tachiyomi.ui.home.TopLevelRoute
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class QuietTest {
    private var isIdle = true
    private val inFront = MutableStateFlow(true)
    private var looks = 0
    private val done = mutableListOf<String>()

    private fun TestScope.quiet() = Quiet({ testScheduler.currentTime }, { val _ = inFront.first { it } }) {
        looks++
        isIdle && inFront.value
    }

    private fun TestScope.after(millis: Long) {
        advanceTimeBy(millis)
        runCurrent()
    }

    @Test
    fun `it waits for as long as something is touched`() = runTest {
        val quiet = quiet()
        backgroundScope.launch { quiet.then { done += "Browse" } }
        after(500)
        quiet.stir()
        after(500)
        done.shouldBeEmpty()
        after(100)
        done shouldContainExactly listOf("Browse")
    }

    @Test
    fun `a finger that rests is a touch until it is lifted`() = runTest {
        val quiet = quiet()
        quiet.touch(isDown = true)
        backgroundScope.launch { quiet.then { done += "Browse" } }
        after(5_000)
        done.shouldBeEmpty()
        quiet.touch(isDown = false)
        after(500)
        done.shouldBeEmpty()
        after(500)
        done shouldContainExactly listOf("Browse")
    }

    @Test
    fun `it waits while there is something to type in`() = runTest {
        val quiet = quiet()
        quiet.focus(hasFocus = true)
        backgroundScope.launch { quiet.then { done += "Browse" } }
        after(60_000)
        done.shouldBeEmpty()
        quiet.focus(hasFocus = false)
        after(1_000)
        done shouldContainExactly listOf("Browse")
    }

    @Test
    fun `only a tab never built is, but not Browse, nor any on a small device`() {
        fun ahead(tab: TopLevelRoute, wasBuilt: Boolean = false, isLowOnMemory: Boolean = false) =
            Quiet.goesAhead(tab, wasBuilt, isLowOnMemory)

        ahead(TopLevelRoute.Library) shouldBe true
        ahead(TopLevelRoute.Library, wasBuilt = true) shouldBe false
        ahead(TopLevelRoute.Library, isLowOnMemory = true) shouldBe false
        ahead(TopLevelRoute.Browse) shouldBe false
    }

    @Test
    fun `it waits for the page, and a while after`() = runTest {
        isIdle = false
        val quiet = quiet()
        backgroundScope.launch { quiet.then { done += "Browse" } }
        after(5_000)
        isIdle = true
        after(500)
        done.shouldBeEmpty()
        after(200)
        done shouldContainExactly listOf("Browse")
    }

    @Test
    fun `behind another app it does nothing at all, and starts over after it`() = runTest {
        inFront.value = false
        val quiet = quiet()
        backgroundScope.launch { quiet.then { done += "Browse" } }
        after(60_000)
        looks shouldBe 1
        inFront.value = true
        after(500)
        done.shouldBeEmpty()
        after(200)
        done shouldContainExactly listOf("Browse")
    }

    @Test
    fun `one after another`() = runTest {
        val quiet = quiet()
        for (tab in listOf("Library", "Browse")) {
            backgroundScope.launch {
                quiet.then {
                    delay(1_000)
                    done += tab
                }
            }
        }
        after(1_600)
        done shouldContainExactly listOf("Library")
        after(1_000)
        done shouldContainExactly listOf("Library", "Browse")
    }
}
