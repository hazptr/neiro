package neiro.migration

import android.content.Context
import android.database.SQLException
import eu.kanade.tachiyomi.util.system.isOnline
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import mihon.domain.migration.models.MigrationFlag
import neiro.downloads.MigrationEnd
import neiro.pill.PillMessages
import org.junit.jupiter.api.Test
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.domain.chapter.model.NoChaptersException
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.model.SourceNotInstalledException
import tachiyomi.i18n.MR
import tachiyomi.source.local.LocalSource
import java.io.IOException

class MoveDownloadsToTargetTest {

    private var flags = setOf(MigrationFlag.CHAPTER)

    private val files = mockk<DownloadFiles>(relaxed = true) {
        coEvery { withFolders<Any?>(any(), any()) } coAnswers { secondArg<suspend () -> Any?>().invoke() }
    }
    private val ends = mockk<MigrationEnds> {
        coEvery { end(any(), any(), any(), any()) } answers {
            firstArg<MigrationEnd>().run!!.isEnded = true
            true
        }
    }
    private val context = mockk<Context>(relaxed = true)
    private val messages = PillMessages()
    private val downloadManager = mockk<eu.kanade.tachiyomi.data.download.DownloadManager>(relaxed = true)
    private val provider = mockk<eu.kanade.tachiyomi.data.download.DownloadProvider>(relaxed = true)

    private val move = MoveDownloadsToTarget(
        context = context,
        preferences = mockk { every { downloads } returns mockk { every { get() } returns true } },
        uploadsPreferences = mockk(relaxed = true),
        provider = provider,
        downloadManager = downloadManager,
        getChaptersByMangaId = mockk(relaxed = true),
        getManga = mockk { coEvery { await(any<Long>()) } returns null },
        messages = messages,
        files = files,
        folders = mockk(relaxed = true),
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
    fun `a move that stops before planning counts the old entry's downloads as not moved, and the old entry stays`() {
        val planned = runBlocking { move.plan(current, target, replace = true) }
        every { downloadManager.getDownloadCount(any<Manga>()) } returns 5
        // The old entry's folder can't be found (or listed, or the target's made): nothing is planned
        coEvery { provider.findMangaDir(any(), any()) } returns null
        runBlocking { move(planned) }
        planned.counts.placed shouldBe 0
        planned.counts.failed shouldBe 5
        coVerify { ends.end(planned.end, 0, 5, false) }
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
        coVerify { ends.end(planned.end, 0, 5, false) }
    }

    @Test
    fun `a cancel while the index is waited for changes nothing`() {
        coEvery { files.awaitIndex() } throws CancellationException()
        val planned = runBlocking { move.plan(current, target, replace = true) }
        shouldThrow<CancellationException> { runBlocking { move(planned) } }
        coVerify(exactly = 0) { ends.end(any(), any(), any(), any()) }
        coVerify(exactly = 0) { downloadManager.cancelQueuedDownloads(any()) }
    }

    /** What is said once the migration was stopped by [error]. */
    private fun said(error: Throwable): String {
        mockkStatic(LOCALIZE, NETWORK)
        try {
            every { context.stringResource(any()) } answers { WORDS.getValue(secondArg()) }
            every { context.isOnline() } returns true
            runBlocking { coroutineScope { move.failed(current, error) } }
        } finally {
            unmockkStatic(LOCALIZE, NETWORK)
        }
        // After that of the downloads
        return generateSequence { messages.messages.tryReceive().getOrNull() }.last().text
    }

    @Test
    fun `what stopped a migration is said without the names of errors`() {
        said(NoChaptersException()) shouldBe "Old: No chapters found"
        said(SourceNotInstalledException()) shouldBe "Old: Source not found"
        // A source's own words
        said(IOException("Session expired")) shouldBe "Old: Session expired"
        said(IllegalStateException("Log in first")) shouldBe "Old: Log in first"
        // Without words, or with the database's
        listOf(IOException(), NullPointerException(), Exception(" "), SQLException("Error code: 13")).forEach {
            said(it) shouldBe "Old: Unknown error"
        }
    }

    /** What is thrown when the library change fails: with [atEnd], or after the move was written down with [inFiles]. */
    private fun stopped(atEnd: Exception? = null, inFiles: Exception? = null): Throwable {
        val planned = runBlocking { move.plan(current, target, replace = true) }
        every { downloadManager.getDownloadCount(any<Manga>()) } returns 5
        coEvery { provider.findMangaDir(any(), any()) } answers {
            if (inFiles != null) planned.run.isWritten = true
            throw inFiles ?: IOException("No folder")
        }
        coEvery { ends.end(any(), any(), any(), any()) } answers {
            planned.run.failure = atEnd
            false
        }
        return shouldThrow<Exception> { runBlocking { move(planned) } }
    }

    @Test
    fun `a library that can't be changed is said plainly, and the log has what kept it`() {
        val why = IllegalStateException("The library couldn't be changed")
        stopped(atEnd = why).let {
            it.cause shouldBe why
            said(it) shouldBe "Old: Unknown error"
        }
        val lost = IOException("Couldn't list Moonrise")
        stopped(inFiles = lost).let {
            it.cause shouldBe lost
            said(it) shouldBe "Old: Unknown error"
        }
    }

    private companion object {
        const val LOCALIZE = "tachiyomi.core.common.i18n.LocalizeKt"
        const val NETWORK = "eu.kanade.tachiyomi.util.system.NetworkExtensionsKt"

        val WORDS = mapOf(
            MR.strings.no_chapters_error to "No chapters found",
            MR.strings.loader_not_implemented_error to "Source not found",
            MR.strings.unknown_error to "Unknown error",
        )
    }
}
