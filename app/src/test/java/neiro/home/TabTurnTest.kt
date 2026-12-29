package neiro.home

import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.ui.layout.PinnableContainer
import eu.kanade.tachiyomi.ui.home.HomeRoute
import eu.kanade.tachiyomi.ui.home.TopLevelRoute
import eu.kanade.tachiyomi.ui.home.TopLevelRoute.Browse
import eu.kanade.tachiyomi.ui.home.TopLevelRoute.History
import eu.kanade.tachiyomi.ui.home.TopLevelRoute.Library
import eu.kanade.tachiyomi.ui.home.TopLevelRoute.Updates
import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.longs.shouldBeInRange
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import neiro.look.LookMotion
import neiro.look.TabFill
import org.junit.jupiter.api.Test

class TabTurnTest {

    private val words = listOf(HomeRoute, Updates, History)
    private val turn = TabTurn(PagerState { 5 })
    private val pins = mutableMapOf<Any, Int>()

    /** 16 ms a frame. */
    private class Frames : MonotonicFrameClock {
        var millis = 0L
            private set

        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
            yield()
            millis += 16
            return onFrame(millis * 1_000_000)
        }
    }

    init {
        for (tab in words + Library + Browse) {
            turn.add(tab, container(tab), TabFill(isIn = true))
        }
    }

    private fun container(tab: Any) = object : PinnableContainer {
        override fun pin(): PinnableContainer.PinnedHandle {
            pins.merge(tab, 1, Int::plus)
            return PinnableContainer.PinnedHandle { pins.merge(tab, -1, Int::plus) }
        }
    }

    private val pinned get() = pins.filterValues { it > 0 }.keys

    /** Runs it to the end; for how long. */
    private suspend fun run(to: TopLevelRoute): Long {
        val frames = Frames()
        withContext(frames) { turn.run(to, LookMotion()) }
        return frames.millis
    }

    @Test
    fun `the page left goes once the new one is whole`() = runTest {
        turn.start(Library, Browse, words)
        turn.left shouldBe Library
        turn.seen shouldBe 1f
        pinned shouldBe setOf(Library)
        run(Browse) shouldBeInRange 48L..80L
        turn.left shouldBe null
        pinned shouldBe emptySet()
    }

    @Test
    fun `it stays while the new one is built, and never for long`() = runTest {
        turn.add(Browse, container(Browse), TabFill(isIn = false))
        turn.start(Library, Browse, words)
        run(Browse) shouldBeInRange 230L..300L
        turn.left shouldBe null
    }

    @Test
    fun `a page built meanwhile lets go of it`() = runTest {
        val fill = TabFill(isIn = false)
        turn.add(Browse, container(Browse), fill)
        turn.start(Library, Browse, words)
        withContext(Frames()) {
            val built = async { fill.run() }
            turn.run(Browse, LookMotion())
            built.isCompleted shouldBe true
        }
        turn.left shouldBe null
    }

    @Test
    fun `back to the page left it turns round, on to another the one seen stays`() {
        turn.start(Library, Browse, words)
        turn.start(Browse, HomeRoute, words)
        turn.left shouldBe Library
        turn.seen shouldBe 1f
        turn.isGoing(Library) shouldBe false
        turn.start(HomeRoute, Library, words)
        turn.left shouldBe HomeRoute
        turn.seen shouldBe 0f
        turn.isGoing(HomeRoute) shouldBe true
        pinned shouldBe setOf(HomeRoute)
    }

    @Test
    fun `without the page there is nothing to keep`() {
        turn.remove(Library)
        turn.start(Library, Browse, words)
        turn.left shouldBe null
        pinned shouldBe emptySet()
    }

    @Test
    fun `Home's words stay with the page left`() {
        turn.start(History, Library, words)
        turn.wordsAt(3f, words) shouldBe 2f
        turn.wordsSeen(3f, words) shouldBe 1f
        turn.end()
        turn.wordsAt(3f, words) shouldBe 3f

        // They come with theirs
        turn.start(Library, Updates, words)
        turn.wordsAt(1f, words) shouldBe 1f
        turn.wordsSeen(1f, words) shouldBe 0f
        turn.markAt(1f, words) shouldBe 1f
    }

    @Test
    fun `their mark slides from one to another from where it is`() = runTest {
        turn.start(HomeRoute, History, words)
        turn.wordsAt(2f, words) shouldBe 0f
        turn.wordsSeen(2f, words) shouldBe 1f
        turn.markAt(2f, words) shouldBe 0f
        turn.start(History, Updates, words)
        turn.markAt(1f, words) shouldBe 0f
        withContext(Frames()) { turn.slideWords(LookMotion()) }
        turn.markAt(1f, words) shouldBe (1f plusOrMinus 0.001f)
    }
}
