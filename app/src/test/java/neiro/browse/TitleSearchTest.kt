package neiro.browse

import androidx.lifecycle.viewModelScope
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.ui.browse.source.globalsearch.SearchItemResult
import eu.kanade.tachiyomi.ui.browse.source.globalsearch.SourceFilter
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import neiro.library.HiddenSeries
import neiro.network.AsksUser
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore
import tachiyomi.domain.manga.interactor.NetworkToLocalManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class TitleSearchTest {

    private val found = SManga.create().apply {
        url = "/a"
        title = "a"
    }

    /** A source that answers [titles], or fails without any. */
    private fun source(id: Long, titles: List<SManga>?) = mockk<Source> {
        every { this@mockk.id } returns id
        every { name } returns "source $id"
        every { lang } returns "en"
        every { getFilterList() } returns FilterList()
        coEvery { getSearchManga(any(), any(), any()) } answers {
            MangasPage(titles ?: throw IOException(), false)
        }
    }

    /** With [pinned] pinned out of all [sources]. */
    private fun search(sources: List<Source>, pinned: List<Source>): TitleSearchViewModel {
        val preferences = SourcePreferences(InMemoryPreferenceStore()).let { real ->
            mockk<SourcePreferences>(relaxed = true) {
                every { enabledLanguages } returns InMemoryPreferenceStore.InMemoryPreference("l", setOf("en"), setOf())
                every { disabledSources } returns InMemoryPreferenceStore.InMemoryPreference("d", setOf(), setOf())
                every { pinnedSources } returns
                    InMemoryPreferenceStore.InMemoryPreference("p", pinned.map { "${it.id}" }.toSet(), setOf())
                every { globalSearchFilterState } returns real.globalSearchFilterState
            }
        }
        return TitleSearchViewModel(
            sourcePreferences = preferences,
            sourceManager = mockk<SourceManager> {
                coEvery { this@mockk.get(any()) } answers { sources.find { it.id == firstArg<Long>() } }
                coEvery { getAll() } returns sources
            },
            extensionManager = mockk(),
            networkToLocalManga = mockk<NetworkToLocalManga> {
                coEvery { this@mockk.invoke(any<List<Manga>>()) } answers { firstArg() }
            },
            getManga = mockk(),
            browsePreferences = BrowsePreferences(InMemoryPreferenceStore()),
            getHistory = mockk { every { subscribe(any()) } returns flowOf(emptyList()) },
        )
    }

    /** What each source answered in the end: how many titles, null for an error. */
    private fun TitleSearchViewModel.answers(count: Int): Map<Long, Int?> = runBlocking {
        val state = withTimeout(10.seconds) {
            state.first { it.items.size == count && it.progress == count }
        }
        viewModelScope.coroutineContext.job.cancelAndJoin()
        state.items.entries.associate { (source, result) ->
            source.id to (result as? SearchItemResult.Success)?.result?.size
        }
    }

    @BeforeEach
    fun prepare() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        HiddenSeries.publish(emptySet(), emptySet())
    }

    @AfterEach
    fun clean() {
        HiddenSeries.reset()
        Dispatchers.resetMain()
    }

    @Test
    fun `pinned sources with nothing, all the others are searched`() {
        val empty = source(1, emptyList())
        val failing = source(2, null)
        val search = search(listOf(empty, failing, source(3, listOf(found))), pinned = listOf(empty, failing))
        search.searchTitles("a", "")
        search.answers(3) shouldBe mapOf(1L to 0, 2L to null, 3L to 1)
        search.searchedIn.value shouldBe TitleSearchViewModel.SearchedIn.ALL
        // Their answers are kept
        coVerify(exactly = 1) { empty.getSearchManga(any(), any(), any()) }
        coVerify(exactly = 1) { failing.getSearchManga(any(), any(), any()) }
    }

    @Test
    fun `a title found, or no answer at all, and the others are left alone`() {
        listOf(source(1, listOf(found)) to 1, source(1, null) to null).forEach { (pin, count) ->
            val other = source(2, listOf(found))
            val search = search(listOf(pin, other), pinned = listOf(pin))
            search.searchTitles("a", "")
            search.answers(1) shouldBe mapOf(1L to count)
            search.searchedIn.value shouldBe TitleSearchViewModel.SearchedIn.PINNED
            coVerify(exactly = 0) { other.getSearchManga(any(), any(), any()) }
        }
    }

    @Test
    fun `the next query starts at the pinned sources again`() {
        val pin = source(1, emptyList())
        val search = search(listOf(pin, source(2, emptyList())), pinned = listOf(pin))
        search.searchTitles("a", "")
        runBlocking { withTimeout(10.seconds) { search.state.first { it.items.size == 2 && it.progress == 2 } } }
        coEvery { pin.getSearchManga(any(), any(), any()) } returns MangasPage(listOf(found), false)
        search.searchTitles("b", "")
        search.answers(1) shouldBe mapOf(1L to 1)
        search.state.value.sourceFilter shouldBe SourceFilter.PinnedOnly
    }

    @Test
    fun `a check turned down for one source leaves the others theirs, and all ask only while he is there`() {
        val askers = ConcurrentHashMap<Long, AsksUser>()
        val sources = (1L..3L).map { id ->
            source(id, listOf(found)).also {
                coEvery { it.getSearchManga(any(), any(), any()) } answers {
                    askers[id] = AsksUser.here()!!
                    MangasPage(listOf(found), false)
                }
            }
        }
        val search = search(sources, pinned = sources)
        search.searchTitles("a", "")
        search.answers(3).size shouldBe 3
        fun mayAsk() = askers.filterValues { it.mayAsk }.keys

        askers.getValue(1).turnDown()
        mayAsk() shouldBe setOf(2L, 3L)
        search.neiroAsking.isLeft = true
        mayAsk() shouldBe emptySet()
        search.neiroAsking.isLeft = false
        mayAsk() shouldBe setOf(2L, 3L)
    }

    @Test
    fun `nothing is found only once every source has answered`() {
        val none = SearchItemResult.Success(emptyList())
        val error = SearchItemResult.Error(IOException())
        TitleSearchViewModel.foundNothing(emptyList()) shouldBe false
        TitleSearchViewModel.foundNothing(listOf(none, SearchItemResult.Loading)) shouldBe false
        TitleSearchViewModel.foundNothing(listOf(error, error)) shouldBe false
        TitleSearchViewModel.foundNothing(listOf(none, error)) shouldBe true
        TitleSearchViewModel.foundNothing(listOf(none, SearchItemResult.Success(listOf(Manga.create())))) shouldBe false
    }
}
