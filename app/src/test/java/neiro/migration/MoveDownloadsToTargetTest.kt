package neiro.migration

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import mihon.domain.migration.models.MigrationFlag
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.model.Manga
import tachiyomi.source.local.LocalSource

class MoveDownloadsToTargetTest {

    private var flags = setOf(MigrationFlag.CHAPTER)

    private val files = mockk<DownloadFiles>(relaxed = true) {
        coEvery { withFolders<Any?>(any(), any()) } coAnswers { secondArg<suspend () -> Any?>().invoke() }
    }
    private val ends = mockk<MigrationEnds> { coEvery { end(any(), any(), any(), any()) } returns true }
    private val downloadManager = mockk<eu.kanade.tachiyomi.data.download.DownloadManager>(relaxed = true)
    private val provider = mockk<eu.kanade.tachiyomi.data.download.DownloadProvider>(relaxed = true)

    private val move = MoveDownloadsToTarget(
        context = mockk(relaxed = true),
        preferences = mockk { every { downloads } returns mockk { every { get() } returns true } },
        uploadsPreferences = mockk(relaxed = true),
        libraryPreferences = mockk(relaxed = true),
        provider = provider,
        downloadManager = downloadManager,
        getChaptersByMangaId = mockk(relaxed = true),
        getManga = mockk { coEvery { await(any<Long>()) } returns null },
        messages = MigrationMessages(),
        files = files,
        ends = ends,
        chapterRepository = mockk(relaxed = true),
        sourceManager = mockk(relaxed = true),
        sourcePreferences = mockk { every { migrationFlags } returns mockk { every { get() } answers { flags } } },
    )

    private val current = Manga.create().copy(id = 1, source = 5, title = "Old")
    private val target = Manga.create().copy(id = 2, source = 6, title = "New")

    @Test
    fun `a Local source series gets no downloads`() {
        val planned = runBlocking { move.plan(current, target.copy(source = LocalSource.ID), replace = true) }
        planned.current shouldBe null
        planned.target shouldBe null
    }

    @Test
    fun `rows take the read state only with the Chapters option`() {
        runBlocking { move.plan(current, target, replace = true) }.chapterState shouldBe true
        flags = emptySet()
        runBlocking { move.plan(current, target, replace = true) }.chapterState shouldBe false
    }

    @Test
    fun `the old entry stays in the library while some downloads are still with it`() {
        val planned = runBlocking { move.plan(current, target, replace = true) }
        planned.keepsOld shouldBe false
        planned.counts.placed = 3
        planned.keepsOld shouldBe false
        planned.counts.failed = 1
        planned.keepsOld shouldBe true
    }

    @Test
    fun `a move that stops before planning counts the old entry's downloads as not moved, and the old entry stays`() {
        val planned = runBlocking { move.plan(current, target, replace = true) }
        every { downloadManager.getDownloadCount(any<Manga>()) } returns 5
        // The old entry's folder can't be found (or listed, or the target's made): nothing is planned
        coEvery { provider.findMangaDir(any(), any()) } returns null
        runBlocking { move(planned) }
        planned.counts.placed shouldBe 0
        planned.counts.failed shouldBe 5
        planned.keepsOld shouldBe true
        coVerify { ends.end(planned.end!!, 0, 5, false) }
    }

    @Test
    fun `downloads the index doesn't know yet are waited for, so the old entry stays with them`() {
        var known = false
        coEvery { files.awaitIndex() } answers { known = true }
        every { downloadManager.getDownloadCount(any<Manga>()) } answers { if (known) 5 else 0 }
        coEvery { provider.findMangaDir(any(), any()) } returns null
        val planned = runBlocking { move.plan(current, target, replace = true) }
        runBlocking { move(planned) }
        planned.counts.failed shouldBe 5
        planned.keepsOld shouldBe true
    }

    @Test
    fun `a cancel while the index is waited for changes nothing`() {
        coEvery { files.awaitIndex() } throws CancellationException()
        val planned = runBlocking { move.plan(current, target, replace = true) }
        shouldThrow<CancellationException> { runBlocking { move(planned) } }
        coVerify(exactly = 0) { ends.end(any(), any(), any(), any()) }
        coVerify(exactly = 0) { downloadManager.cancelQueuedDownloads(any()) }
    }
}
