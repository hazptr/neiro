package neiro.discover

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import neiro.series.FakeSharedPreferences
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.domain.manga.model.Manga
import java.io.IOException
import kotlin.time.Duration.Companion.seconds

class DiscoverFillTest {

    private val state = AndroidPreferenceStore(FakeSharedPreferences()).getString("fill", "")
    private var library = emptyList<Manga>()
    private val installed = MutableStateFlow(setOf(1L, 2L, 3L))
    private val stored = HashSet<Long>()
    private val unsupported = HashSet<Long>()
    private var isHeld = false
    private val asked = mutableListOf<Long>()
    private var answer: suspend (Long) -> Unit = { stored += it }

    private fun series(ids: LongRange, source: (Long) -> Long = { 1 + it % 3 }) =
        ids.map { Manga.create().copy(id = it, source = source(it)) }

    private fun create() = DiscoverFill(
        state = state,
        reading = { usable -> library.filter { !usable || it.source in installed.value }.map { ReadSeries(it, 10) } },
        lacks = { it.source !in unsupported && it.id !in stored },
        mayFetch = { !isHeld },
        fetch = {
            asked += it.id
            answer(it.id)
        },
        sources = installed,
    )

    /** The app from its start until it's killed. */
    private suspend fun TestScope.app(whileOpen: suspend (DiscoverFill) -> Unit = {}) {
        val fill = create()
        val job = backgroundScope.launch { fill.run() }
        advanceTimeBy(10.seconds)
        whileOpen(fill)
        advanceTimeBy(10.seconds)
        job.cancel()
        backgroundScope.coroutineContext.job.children.forEach { it.join() }
    }

    @Test
    fun `asks for the ten read last once, and nothing on later starts`() = runTest {
        library = series(1L..30L)
        app()
        asked shouldBe (1L..10L).toList()
        asked.clear()
        library = series(40L..50L) + library
        app()
        asked.shouldBeEmpty()
    }

    @Test
    fun `an empty library is not filled later`() = runTest {
        app()
        library = series(1L..5L)
        app()
        asked.shouldBeEmpty()
    }

    @Test
    fun `stored and unsupported ones take no turn`() = runTest {
        library = series(1L..30L)
        stored += listOf(1L, 2L)
        unsupported += 1L
        app()
        asked shouldBe (4L..30L).filter { it % 3 != 0L }.take(10)
    }

    @Test
    fun `a source that comes later takes what is left, also after a restart`() = runTest {
        library = series(1L..12L) { if (it <= 6) 7 else 1 }
        installed.value = setOf(1L)
        app()
        asked shouldBe (7L..12L).toList()
        app { installed.value = setOf(1L, 7L) }
        asked shouldBe (7L..12L) + (1L..4L)
        app()
        asked.size shouldBe 10
    }

    @Test
    fun `waits while it may not, and a failure isn't asked again`() = runTest {
        library = series(1L..3L)
        isHeld = true
        app()
        asked.shouldBeEmpty()
        isHeld = false
        answer = { throw IOException() }
        app()
        app()
        asked shouldBe listOf(1L, 2L, 3L)
    }

    @Test
    fun `killed in a request it goes on with the next`() = runTest {
        library = series(1L..4L)
        val never = CompletableDeferred<Unit>()
        answer = { if (it == 2L) never.await() }
        app()
        asked shouldBe listOf(1L, 2L)
        app()
        asked shouldBe listOf(1L, 2L, 3L, 4L)
    }

    @Test
    fun `a restore fills again`() = runTest {
        app {
            library = series(1L..3L)
            it.onRestored()
        }
        asked shouldBe listOf(1L, 2L, 3L)
    }
}
