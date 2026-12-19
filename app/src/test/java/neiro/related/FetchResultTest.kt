package neiro.related

import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.runTest
import neiro.related.RelatedTitlesSheetViewModel.Result
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.Manga
import java.io.IOException

class FetchResultTest {

    private val stored = listOf(Manga.create().copy(id = 1, url = "/a"))
    private val fetched = listOf(Manga.create().copy(id = 2, url = "/b"))

    @Test
    fun `a fetched section replaces the stored one`() = runTest {
        fetchResult(stored) { fetched } shouldBe Result.Success(fetched)
    }

    @Test
    fun `a failed refresh shows the stored titles with the error`() = runTest {
        val error = IOException("HTTP 503")
        fetchResult(stored) { throw error } shouldBe Result.Success(stored, error = error)
    }

    @Test
    fun `a failed first fetch is an error`() = runTest {
        val error = IOException("HTTP 503")
        fetchResult(null) { throw error } shouldBe Result.Error(error)
    }

    @Test
    fun `nothing to fetch with keeps the stored titles`() = runTest {
        fetchResult(stored) { null } shouldBe Result.Success(stored)
        fetchResult(null) { null } shouldBe Result.Success(emptyList())
    }
}
