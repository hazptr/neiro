package neiro.home

import android.os.Trace
import android.util.Log
import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import eu.kanade.tachiyomi.ui.home.TopLevelRoute
import eu.kanade.tachiyomi.ui.home.TopLevelRoute.Browse
import eu.kanade.tachiyomi.ui.home.TopLevelRoute.History
import eu.kanade.tachiyomi.ui.home.TopLevelRoute.Library
import eu.kanade.tachiyomi.ui.home.TopLevelRoute.Updates
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.mockk.every
import io.mockk.just
import io.mockk.mockkStatic
import io.mockk.runs
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class CurrentTabTest {
    private var tab by mutableStateOf<TopLevelRoute>(Library)
    private var isSelecting by mutableStateOf(false)
    private val composed = mutableListOf<TopLevelRoute>()
    private val said = mutableListOf<Pair<TopLevelRoute, Boolean>>()
    private val clock = BroadcastFrameClock()

    init {
        mockkStatic(Log::class, Trace::class)
        every { Trace.beginSection(any()) } just runs
        every { Trace.endSection() } just runs
        every { Log.e(any(), any(), any()) } answers { throw thirdArg<Throwable>() }
    }

    private object Nothing : AbstractApplier<Unit>(Unit) {
        override fun insertBottomUp(index: Int, instance: Unit) = Unit
        override fun insertTopDown(index: Int, instance: Unit) = Unit
        override fun move(from: Int, to: Int, count: Int) = Unit
        override fun onClear() = Unit
        override fun remove(index: Int, count: Int) = Unit
    }

    /** Asks in its own body, as a page does. */
    @Composable
    private fun Page(tab: TopLevelRoute) {
        val _ = isCurrentTab(tab)
        composed += tab
    }

    /** Says whether something is selected in it, as Library and Updates do. */
    @Composable
    private fun Says(tab: TopLevelRoute, isSelecting: Boolean) = WhileCurrentTab(tab) {
        LaunchedEffect(isSelecting) { said += tab to isSelecting }
    }

    private fun TestScope.frame() {
        Snapshot.sendApplyNotifications()
        runCurrent()
        clock.sendFrame(0)
        runCurrent()
    }

    private fun runTabs(content: @Composable () -> Unit, test: TestScope.() -> Unit) = runTest {
        val recomposer = Recomposer(backgroundScope.coroutineContext + clock)
        backgroundScope.launch(clock) { recomposer.runRecomposeAndApplyChanges() }
        val composition = Composition(Nothing, recomposer)
        composition.setContent {
            CompositionLocalProvider(LocalCurrentTab provides { tab }, content)
        }
        frame()
        test()
        composition.dispose()
        recomposer.cancel()
    }

    @Test
    fun `a change of tab composes only the one left and the one opened`() = runTabs(
        content = { for (tab in listOf(Library, Updates, History, Browse)) Page(tab) },
    ) {
        composed.clear()
        tab = History
        frame()
        composed shouldContainExactly listOf(Library, History)
    }

    @Test
    fun `a tab out of sight says nothing of its selection, and says it again when it is back`() = runTabs(
        content = {
            Says(Library, isSelecting)
            Says(Updates, isSelecting = false)
        },
    ) {
        said shouldContainExactly listOf(Library to false)
        said.clear()
        isSelecting = true
        frame()
        said shouldContainExactly listOf(Library to true)
        said.clear()

        // Browse has nothing to select
        tab = Browse
        frame()
        said.shouldBeEmpty()
        tab = Updates
        frame()
        said shouldContainExactly listOf(Updates to false)
        said.clear()

        tab = Library
        frame()
        said shouldContainExactly listOf(Library to true)
    }
}
