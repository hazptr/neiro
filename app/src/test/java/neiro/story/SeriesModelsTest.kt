package neiro.story

import eu.kanade.tachiyomi.ui.manga.MangaViewModel
import io.kotest.matchers.shouldNotBe
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import neiro.related.SeriesRelatedViewModel
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class SeriesModelsTest {

    private var series = Manga.create().copy(id = 1, favoriteAt = Instant.fromEpochMilliseconds(1), initialized = true)
    private var chapters = listOf(Chapter.create())

    private val mangas = mockk<MangaViewModel.Factory> {
        every { create(any(), any()) } answers { mockk<MangaViewModel>(relaxed = true) }
    }
    private val related = mockk<SeriesRelatedViewModel.Factory> {
        every { create(any()) } answers { mockk<SeriesRelatedViewModel>(relaxed = true) }
    }
    private val models by lazy {
        val ahead = mockk<SeriesAhead> {
            coEvery { anew(any()) } answers { SeriesAhead.Read(series, chapters, chapters, mockk()) }
        }
        SeriesModels(ahead, mangas, { mockk(relaxed = true) }, related)
    }

    private fun test(run: suspend TestScope.() -> Unit) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        run()
    }

    @AfterEach
    fun reset() = Dispatchers.resetMain()

    private fun made(times: Int) = verify(exactly = times) { mangas.create(any(), any()) }

    @Test
    fun `a page gets what was made while its cover was held, once`() = test {
        models.pressed(1)
        advanceTimeBy(100)
        made(1)
        val first = models.manga(1, isFromSource = false)
        made(1)
        models.related(1)
        verify(exactly = 1) { related.create(1) }
        models.manga(1, isFromSource = false) shouldNotBe first
    }

    @Test
    fun `a touch does nothing to a series outside the library, or without details or chapters`() = test {
        val known = series
        for (other in listOf(known.copy(favoriteAt = null), known.copy(initialized = false))) {
            series = other
            models.pressed(1)
            advanceTimeBy(100)
        }
        series = known
        chapters = emptyList()
        models.pressed(1)
        advanceTimeBy(100)
        made(0)
    }

    @Test
    fun `a finger that scrolls makes nothing`() = test {
        models.pressed(1)
        advanceTimeBy(10)
        models.drop()
        advanceTimeBy(100)
        made(0)
    }

    @Test
    fun `another series and one from its source get their own`() = test {
        models.pressed(1)
        advanceTimeBy(100)
        models.manga(2, isFromSource = false)
        verify(exactly = 1) { mangas.create(2, false) }
        models.pressed(1)
        advanceTimeBy(100)
        models.manga(1, isFromSource = true)
        verify(exactly = 1) { mangas.create(1, true) }
    }

    @Test
    fun `what no page took is gone after a while`() = test {
        models.pressed(1)
        advanceTimeBy(5000)
        models.manga(1, isFromSource = false)
        made(2)
    }
}
