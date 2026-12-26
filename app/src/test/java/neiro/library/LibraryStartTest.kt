package neiro.library

import eu.kanade.tachiyomi.source.Source
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import tachiyomi.domain.source.model.StubSource
import tachiyomi.domain.source.repository.StubSourceRepository
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.source.local.LocalSource

class LibraryStartTest {

    private fun TestScope.searches(query: MutableStateFlow<String?>): List<Pair<Long, String?>> {
        val out = mutableListOf<Pair<Long, String?>>()
        backgroundScope.launch { typed(query).collect { out += currentTime to it } }
        runCurrent()
        return out
    }

    @Test
    fun `without a search the library doesn't wait`() = runTest {
        searches(MutableStateFlow(null)) shouldBe listOf(0L to null)
    }

    @Test
    fun `a search goes on when typing pauses, and is gone at once`() = runTest {
        val query = MutableStateFlow<String?>(null)
        val searches = searches(query)
        for (text in listOf("o", "on", "one")) {
            query.value = text
            advanceTimeBy(100)
        }
        searches shouldBe listOf(0L to null)
        advanceTimeBy(151)
        searches.last() shouldBe (450L to "one")
        query.value = ""
        runCurrent()
        searches.last() shouldBe (451L to "")
    }

    @Test
    fun `a search opened with the library isn't dropped`() = runTest {
        val searches = searches(MutableStateFlow("one"))
        searches shouldBe emptyList()
        advanceTimeBy(251)
        searches shouldBe listOf(250L to "one")
    }

    @Test
    fun `sources seen before are named without the extensions`() = runTest {
        val local = mockk<LocalSource>()
        val seen = StubSource(1, "en", "Seen")
        val new = mockk<Source>()
        val stored = mockk<StubSourceRepository> {
            coEvery { getStubSource(any()) } returns null
            coEvery { getStubSource(1) } returns seen
        }
        val loaded = mockk<SourceManager> { coEvery { getOrStub(2) } returns new }
        val sources = LibrarySources(stored, local, loaded)
        sources.named(setOf(0, 1)) shouldBe mapOf(0L to local, 1L to seen)
        coVerify(exactly = 0) { loaded.getOrStub(any()) }
        sources.named(setOf(1, 2)) shouldBe mapOf(1L to seen, 2L to new)
    }
}
