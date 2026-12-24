package neiro.home

import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import mihon.core.navigation.MangaRoute
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.MangaRepository

class LinkedSeriesTest {

    private val getManga = GetManga(
        mockk<MangaRepository> {
            coEvery { getMangaById(any()) } throws NullPointerException("ResultSet returned null")
            coEvery { getMangaById(1) } returns Manga.create().copy(id = 1)
        },
    )

    @Test
    fun `a link opens its series, and nothing once the series is gone`() = runTest {
        linkedSeries(1, getManga) shouldBe MangaRoute(1)
        linkedSeries(2, getManga) shouldBe null
    }
}
