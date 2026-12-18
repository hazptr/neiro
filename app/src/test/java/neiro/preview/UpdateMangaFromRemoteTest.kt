package neiro.preview

import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mihon.domain.source.interactor.UpdateMangaFromRemote
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.Manga

class UpdateMangaFromRemoteTest {

    @Test
    fun `chapters are fetched while details are still loading`() {
        val manga = Manga.create().copy(id = 1L, source = 1L)
        val chaptersStarted = CompletableDeferred<Unit>()
        val chapters = listOf(SChapter.create().apply { url = "/1" })
        val update = SMangaUpdate(
            manga = {
                chaptersStarted.await()
                SManga.create()
            },
            chapters = {
                chaptersStarted.complete(Unit)
                chapters
            },
        )
        val source = mockk<Source> {
            every { id } returns 1L
            every { language } returns "en"
            coEvery { getMangaUpdate(any(), any(), any(), any()) } returns update
        }
        val synced = mutableListOf<List<SChapter>>()
        val interactor = UpdateMangaFromRemote(
            sourceManager = mockk(relaxed = true),
            chapterRepository = mockk { coEvery { getChapterByMangaId(any()) } returns emptyList() },
            mangaRepository = mockk(relaxed = true) { coEvery { getMangaById(any()) } returns manga },
            syncChaptersWithSource = mockk {
                coEvery { await(capture(synced), any(), any(), any(), any()) } returns emptyList()
            },
            coverCache = mockk(relaxed = true),
            libraryPreferences = mockk(relaxed = true),
            downloadManager = mockk(relaxed = true),
            previewHooks = mockk(relaxed = true),
        )

        val result = runBlocking {
            withTimeout(5_000) {
                interactor(source, manga, updateDetails = true, updateChapters = true)
            }
        }

        result.isSuccess shouldBe true
        synced shouldBe listOf(chapters)
    }
}
