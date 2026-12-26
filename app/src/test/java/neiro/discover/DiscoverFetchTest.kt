package neiro.discover

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.Manga
import java.io.IOException

class DiscoverFetchTest {

    private fun manga(id: Long) = Manga.create().copy(id = id)
    private val fetched = mutableListOf<Long>()
    private var covers = 0

    private fun TestScope.fetch(
        may: (Manga) -> Boolean = { true },
        gives: (Manga) -> Boolean = { true },
        fetch: suspend (Manga) -> Unit = {},
    ) = DiscoverFetch(
        reading = { (1L..20L).map { ReadSeries(manga(it), 10) } },
        gives = { gives(it) },
        mayFetch = { may(it) },
        fetch = {
            fetched += it.id
            fetch(it)
        },
        fetchCovers = { covers++ },
        scope = backgroundScope,
    )

    @Test
    fun `nothing without an update, and only the ones read last`() = runTest {
        val fetch = fetch()
        runCurrent()
        fetched shouldBe emptyList()
        (30L downTo 1L).forEach { fetch.onUpdated(manga(it)) }
        runCurrent()
        fetched shouldBe (10L downTo 1L).toList()
        // Once, after the last
        covers shouldBe 1
    }

    @Test
    fun `one at a time, and a failure doesn't stop the next`() = runTest {
        val answer = CompletableDeferred<Unit>()
        val fetch = fetch {
            answer.await()
            throw IOException()
        }
        fetch.onUpdated(manga(1))
        fetch.onUpdated(manga(2))
        runCurrent()
        fetched shouldBe listOf(1L)
        answer.complete(Unit) shouldBe true
        runCurrent()
        fetched shouldBe listOf(1L, 2L)
    }

    @Test
    fun `none when it may not`() = runTest {
        val fetch = fetch(may = { it.id != 1L })
        fetch.onUpdated(manga(1))
        fetch.onUpdated(manga(2))
        runCurrent()
        fetched shouldBe listOf(2L)
    }

    @Test
    fun `covers come after the last update, whatever that was`() = runTest {
        val fetch = fetch(may = { it.id != 2L }) { throw IOException() }
        listOf(1L, 2L, 30L).forEach { fetch.onUpdated(manga(it)) }
        runCurrent()
        fetched shouldBe listOf(1L)
        covers shouldBe 1
        // None of those read last
        fetch.onUpdated(manga(30))
        runCurrent()
        covers shouldBe 1
    }

    @Test
    fun `a source that turns out to give titles counts at once`() = runTest {
        var offers = false
        val fetch = fetch(gives = { it.id != 2L || offers })
        fetch.onUpdated(manga(1))
        fetch.onUpdated(manga(2))
        runCurrent()
        fetched shouldBe listOf(1L)
        offers = true
        fetch.onUpdated(manga(2))
        runCurrent()
        fetched shouldBe listOf(1L, 2L)
    }
}
