package neiro.preview

import eu.kanade.domain.chapter.interactor.SyncChaptersWithSource
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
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
    fun `chapters are fetched while details are still loading, then the hook is told`() {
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
        val hooks = mockk<PreviewSourceHooks>(relaxed = true)
        val sync = mockk<SyncChaptersWithSource> {
            coEvery { await(capture(synced), any(), any(), any(), any()) } returns emptyList()
        }
        val interactor = UpdateMangaFromRemote(
            sourceManager = mockk(relaxed = true),
            chapterRepository = mockk { coEvery { getChapterByMangaId(any()) } returns emptyList() },
            mangaRepository = mockk(relaxed = true) { coEvery { getMangaById(any()) } returns manga },
            syncChaptersWithSource = sync,
            coverCache = mockk(relaxed = true),
            libraryPreferences = mockk(relaxed = true),
            downloadManager = mockk(relaxed = true),
            previewHooks = hooks,
        )

        val result = runBlocking {
            withTimeout(5_000) {
                interactor(source, manga, updateDetails = true, updateChapters = true)
            }
        }

        result.isSuccess shouldBe true
        synced shouldBe listOf(chapters)
        coVerifyOrder {
            sync.await(any(), any(), any(), any(), any())
            hooks.onUpdate(manga, update, true)
        }
    }

    @Test
    fun `details alone leave the chapters as they are`() = runBlocking<Unit> {
        val manga = Manga.create().copy(id = 1L, source = 1L)
        val known = SChapter.create().apply { url = "/1" }
        val update = SMangaUpdate(SManga.create(), listOf(known))
        val source = mockk<Source> {
            every { id } returns 1L
            every { language } returns "en"
            // As sources do that are asked for no chapters
            coEvery { getMangaUpdate(any(), any(), any(), fetchChapters = false) } returns update
        }
        val sync = mockk<SyncChaptersWithSource>()
        val hooks = mockk<PreviewSourceHooks>(relaxed = true)
        val interactor = UpdateMangaFromRemote(
            sourceManager = mockk(relaxed = true),
            chapterRepository = mockk { coEvery { getChapterByMangaId(any()) } returns emptyList() },
            mangaRepository = mockk(relaxed = true) { coEvery { getMangaById(any()) } returns manga },
            syncChaptersWithSource = sync,
            coverCache = mockk(relaxed = true),
            libraryPreferences = mockk(relaxed = true),
            downloadManager = mockk(relaxed = true),
            previewHooks = hooks,
        )

        interactor(source, manga, updateDetails = true).getOrThrow().newChapters shouldBe emptyList()
        interactor(source, manga).isSuccess shouldBe true
        coVerify(exactly = 0) { sync.await(any(), any(), any(), any(), any()) }
        coVerify(exactly = 2) { hooks.onUpdate(manga, update, false) }
    }
}
