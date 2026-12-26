package neiro.downloads

import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ContentAccess
import tachiyomi.domain.manga.model.Manga
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours

class OpenedChaptersTest {

    private val manga = Manga.create().copy(id = 1)
    private val now = Clock.System.now()
    private var chapters = emptyList<Chapter>()
    private var downloadsNew = true

    private val graph = mockk<OpenedChaptersGraph> {
        every { libraryPreferences.lastUpdatedTimestamp.get() } returns (now - 24.hours).toEpochMilliseconds()
        every { downloadPreferences.downloadNewChapters.get() } answers { downloadsNew }
        coEvery { getChaptersByMangaId.await(1, any()) } answers { chapters }
        coEvery { filterChaptersForDownload.await(manga, any()) } answers { secondArg() }
    }

    @Test
    fun `only what was locked and isn't anymore is downloaded`() {
        val before = listOf(
            chapter(1, ContentAccess.Locked),
            chapter(2, ContentAccess.Locked),
            chapter(3, ContentAccess.Open),
            chapter(4, ContentAccess.Open, "\uD83D\uDD12 Chapter"),
            chapter(5, ContentAccess.Locked),
        )
        val after = listOf(
            chapter(1, ContentAccess.Open),
            chapter(2, ContentAccess.Locked),
            chapter(3, ContentAccess.Open),
            chapter(4, ContentAccess.Open),
            chapter(5, ContentAccess.Unlocked).copy(read = true),
            chapter(6, ContentAccess.Open),
        )
        update(before, after) shouldBe listOf(1L, 4L)
    }

    @Test
    fun `one with a date is downloaded once, by the first update after it`() {
        val since = listOf(chapter(1, ContentAccess.Scheduled(now - 1.hours)))
        update(since, since) shouldBe listOf(1L)
        val longSince = listOf(chapter(1, ContentAccess.Scheduled(now - 48.hours)))
        update(longSince, longSince) shouldBe emptyList()
        val later = listOf(chapter(1, ContentAccess.Scheduled(now + 1.hours)))
        update(later, later) shouldBe emptyList()
    }

    @Test
    fun `nothing while new chapters aren't downloaded`() {
        downloadsNew = false
        update(listOf(chapter(1, ContentAccess.Locked)), listOf(chapter(1, ContentAccess.Open))) shouldBe emptyList()
    }

    private fun update(before: List<Chapter>, after: List<Chapter>): List<Long> = runBlocking {
        val opened = OpenedChapters(graph)
        chapters = before
        val locked = opened.locked(manga)
        chapters = after
        opened.toDownload(manga, locked).map { it.id }
    }

    private fun chapter(id: Long, access: ContentAccess, name: String = "Chapter") =
        Chapter.create().copy(id = id, mangaId = 1, name = name, contentAccess = access)
}
