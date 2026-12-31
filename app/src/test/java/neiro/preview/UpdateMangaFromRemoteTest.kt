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
import io.mockk.slot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mihon.domain.source.interactor.UpdateMangaFromRemote
import neiro.details.Edit
import neiro.details.SeriesEdits
import neiro.details.edited
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.NoChaptersException
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaRemoteUpdate
import kotlin.time.Instant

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
    fun `an id that came is told though the chapters fail`() = runBlocking<Unit> {
        val manga = Manga.create().copy(id = 1L, source = 1L)
        val source = mockk<Source> {
            every { id } returns 1L
            every { language } returns "en"
            coEvery { getMangaUpdate(any(), any(), any(), any()) } returns SMangaUpdate(SManga.create(), emptyList())
        }
        val hooks = mockk<PreviewSourceHooks>(relaxed = true)
        val interactor = UpdateMangaFromRemote(
            sourceManager = mockk(relaxed = true),
            chapterRepository = mockk { coEvery { getChapterByMangaId(any()) } returns emptyList() },
            mangaRepository = mockk(relaxed = true) { coEvery { getMangaById(any()) } returns manga },
            syncChaptersWithSource = mockk {
                coEvery { await(any(), any(), any(), any(), any()) } throws NoChaptersException()
            },
            coverCache = mockk(relaxed = true),
            libraryPreferences = mockk(relaxed = true),
            downloadManager = mockk(relaxed = true),
            previewHooks = hooks,
        )
        interactor(source, manga, updateChapters = true).isFailure shouldBe true
        coVerify(exactly = 1) { hooks.onDetails(manga) }
        coVerify(exactly = 0) { hooks.onUpdate(any(), any(), any()) }
    }

    @Test
    fun `the source and Mihon's columns never get the user's edits`() = runBlocking<Unit> {
        val given = Manga.create().copy(
            id = 1L,
            source = 1L,
            title = "Lantern Road",
            author = "A. Writer",
            favoriteAt = Instant.fromEpochSeconds(1),
        )
        val edited = given.edited(SeriesEdits(title = Edit("Lamp Road"), author = Edit("Me")))
        val sent = slot<SManga>()
        val source = mockk<Source> {
            every { id } returns 1L
            every { language } returns "en"
            coEvery { getMangaUpdate(capture(sent), any(), any(), any()) } returns
                SMangaUpdate(SManga.create(), listOf(SChapter.create().apply { url = "/1" }))
        }
        val written = slot<MangaRemoteUpdate>()
        val synced = slot<Manga>()
        val interactor = UpdateMangaFromRemote(
            sourceManager = mockk(relaxed = true),
            chapterRepository = mockk { coEvery { getChapterByMangaId(any()) } returns emptyList() },
            mangaRepository = mockk(relaxed = true) {
                coEvery { getMangaById(any()) } returns edited
                coEvery { updateRemote(capture(written)) } returns true
            },
            syncChaptersWithSource = mockk {
                coEvery { await(any(), capture(synced), any(), any(), any()) } returns emptyList()
            },
            coverCache = mockk(relaxed = true),
            libraryPreferences = mockk { every { updateMangaTitles } returns mockk { every { get() } returns true } },
            downloadManager = mockk(relaxed = true),
            previewHooks = mockk(relaxed = true),
        )
        // Without the details of the answer the series' own go back into the columns
        val _ = interactor(source, edited, updateChapters = true).getOrThrow()
        (sent.captured.title to sent.captured.author) shouldBe ("Lantern Road" to "A. Writer")
        written.captured.title shouldBe "Lantern Road"
        written.captured.author shouldBe "A. Writer"
        written.captured.altTitles shouldBe emptyList()
        synced.captured.title shouldBe "Lantern Road"
    }
}
