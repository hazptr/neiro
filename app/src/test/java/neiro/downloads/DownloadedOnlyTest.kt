package neiro.downloads

import eu.kanade.domain.base.BasePreferences
import eu.kanade.tachiyomi.data.download.DownloadCache
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga

class DownloadedOnlyTest {

    private val chapters = (1L..4L).map { Chapter.create().copy(id = it) }
    private val isOn = MutableStateFlow(false)
    private val cacheChanges = MutableSharedFlow<Unit>(replay = 1).apply { val _ = tryEmit(Unit) }
    private val preferences = mockk<BasePreferences> {
        every { downloadedOnly.get() } answers { isOn.value }
        every { downloadedOnly.changes() } returns isOn
    }
    private val cache = mockk<DownloadCache> {
        coEvery { awaitRead() } returns Unit
        every { changes } returns cacheChanges
        every { getDownloadedChapterIds(any(), any(), any(), any()) } returns setOf(2L)
    }
    private val only = DownloadedOnly(preferences, cache)

    @Test
    fun `it limits nothing while it is off`() = runBlocking<Unit> {
        val series = Manga.create().copy(source = 1)
        only.of(series, chapters) shouldBe null
        isOn.value = true
        only.of(series, chapters) shouldBe setOf(2L)
        // Local files are there
        only.of(Manga.create().copy(source = 0), chapters) shouldBe setOf(1L, 2L, 3L, 4L)
    }

    @Test
    fun `downloads count only while it is on`() = runBlocking<Unit> {
        var told = 0
        val following = launch { only.changes.collect { told++ } }
        suspend fun toldAfter(change: suspend () -> Unit): Int {
            repeat(20) { yield() }
            told = 0
            change()
            repeat(20) { yield() }
            return told
        }
        toldAfter { cacheChanges.emit(Unit) } shouldBe 0
        toldAfter { isOn.value = true } shouldBe 1
        toldAfter { cacheChanges.emit(Unit) } shouldBe 1
        toldAfter { isOn.value = false } shouldBe 1
        following.cancel()
    }

    @Test
    fun `the reader keeps the chapter it was opened with, in its place`() {
        val downloaded = listOf(chapters[0], chapters[3])
        DownloadedOnly.withOpened(chapters, downloaded, chapterId = 2).map { it.id } shouldBe listOf(1L, 2L, 4L)
        DownloadedOnly.withOpened(chapters, downloaded, chapterId = 4).map { it.id } shouldBe listOf(1L, 4L)
    }
}
