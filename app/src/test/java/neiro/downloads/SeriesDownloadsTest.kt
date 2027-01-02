package neiro.downloads

import eu.kanade.presentation.manga.DownloadAction
import eu.kanade.tachiyomi.data.download.DownloadManager
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import mihon.core.common.MangaOrdinal
import neiro.place.Place
import neiro.place.PlaceReader
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ContentAccess
import tachiyomi.domain.manga.model.Manga

class SeriesDownloadsTest {

    private val manga = Manga.create().copy(id = 1)
    private val chapters = (1L..9L).map {
        Chapter.create().copy(id = it, mangaId = 1, number = MangaOrdinal.parse("$it"))
    }

    private val manager = mockk<DownloadManager>(relaxed = true) {
        every { getQueuedDownloadsByChapterId() } returns emptyMap()
        every { getDownloadedChapterIds(any(), any()) } returns setOf(5L)
    }

    /** The series stands at chapter 4. */
    private val places = mockk<PlaceReader> {
        coEvery { of(any(), any(), any(), any()) } returns Place(next = chapters[3], ahead = chapters.drop(3))
    }
    private val downloads = SeriesDownloads(manager, places, mockk(), mockk(), mockk())

    @Test
    fun `the next ones are those from the place on that aren't there yet`() = runBlocking<Unit> {
        downloads.start(manga, DownloadAction.NEXT_5_CHAPTERS)
        coVerify {
            manager.downloadChapters(manga, listOf(4L, 6, 7, 8, 9).map { chapters[it.toInt() - 1] }, any(), any())
        }
        downloads.start(manga, DownloadAction.NEXT_1_CHAPTER)
        coVerify { manager.downloadChapters(manga, listOf(chapters[3]), any(), any()) }
    }

    @Test
    fun `the series page's go from the place on too, within what it lists`() {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        var picked: List<Long>? = null
        fun next(action: DownloadAction) = downloads.startNext(scope, manga, action, chapters - chapters[4]) { found ->
            picked = found.map { it.id }
        }
        next(DownloadAction.NEXT_5_CHAPTERS) shouldBe true
        picked shouldBe listOf(4L, 6L, 7L, 8L, 9L)
        picked = null
        next(DownloadAction.UNREAD_CHAPTERS) shouldBe false
        next(DownloadAction.BOOKMARKED_CHAPTERS) shouldBe false
        picked shouldBe null
    }

    @Test
    fun `locked chapters don't count as next ones`() = runBlocking<Unit> {
        val withLocked = chapters.map { if (it.id in 6L..7L) it.copy(contentAccess = ContentAccess.Locked) else it }
        coEvery { places.of(any(), any(), any(), any()) } returns
            Place(next = withLocked[3], ahead = withLocked.drop(3))
        downloads.start(manga, DownloadAction.NEXT_5_CHAPTERS)
        coVerify { manager.downloadChapters(manga, listOf(4L, 8, 9).map { chapters[it.toInt() - 1] }, any(), any()) }
    }
}
