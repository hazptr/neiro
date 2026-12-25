package neiro.updates

import eu.kanade.tachiyomi.data.download.DownloadManager
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import neiro.series.FakeSharedPreferences
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.core.common.preference.TriState
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.asMangaCover
import tachiyomi.domain.updates.interactor.GetUpdates
import tachiyomi.domain.updates.model.UpdatesWithRelations
import tachiyomi.domain.updates.repository.UpdatesRepository
import tachiyomi.domain.updates.service.UpdatesPreferences
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class NewChaptersTest {

    private val preferences = AndroidPreferenceStore(FakeSharedPreferences())
    private val found = MutableStateFlow(0)
    private val list = MutableStateFlow(emptyList<UpdatesWithRelations>())
    private val hidden = MutableStateFlow(emptySet<Long>())
    private var now = 100L

    private fun chapters() = NewChapters(
        preferences,
        found,
        listed = { list },
        shown = { items -> items.map { all -> all.filterNot { it.chapterId in hidden.value } } },
        now = { now },
    )

    private fun chapter(id: Long, at: Long, read: Boolean = false) = UpdatesWithRelations(
        mangaId = 1,
        mangaTitle = "Series",
        chapterId = id,
        chapterName = "Chapter $id",
        scanlator = null,
        chapterUrl = "/c/$id",
        read = read,
        bookmark = false,
        lastPageRead = 0,
        sourceId = 1,
        dateFetch = Instant.fromEpochMilliseconds(at),
        coverData = Manga.create().asMangaCover(),
    )

    private suspend fun NewChapters.becomes(count: Int) = withTimeout(10.seconds) {
        this@becomes.count.first {
            it ==
                count
        }
    }

    @Test
    fun `counts what the list shows, unread and since it was last seen`() = runBlocking<Unit> {
        val chapters = chapters()
        hidden.value = setOf(5)
        list.value =
            listOf(chapter(1, 50), chapter(2, 150), chapter(3, 150), chapter(4, 150, read = true), chapter(5, 150))
        found.value = 9
        chapters.becomes(2)
        list.value = list.value.map { if (it.chapterId == 2L) it.copy(read = true) else it }
        chapters.becomes(1)
        now = 200
        chapters.seen()
        chapters.becomes(0)
        list.value += chapter(6, 250)
        // Also after a restart
        chapters().becomes(1)
    }

    @Test
    fun `nothing is read while an update found nothing`() = runBlocking<Unit> {
        var reads = 0
        val chapters =
            NewChapters(preferences, found, listed = {
                flowOf(emptyList<UpdatesWithRelations>()).also { reads++ }
            }, shown = { it })
        chapters.becomes(0)
        reads shouldBe 0
    }

    @Test
    fun `the list is read by its own filters`() = runBlocking<Unit> {
        val filters = UpdatesPreferences(preferences)
        val repository = mockk<UpdatesRepository> {
            every { subscribeAll(any(), any(), any(), any(), any(), any(), any(), any()) } returns
                flowOf(listOf(chapter(1, 50), chapter(2, 50)))
        }
        val downloads = mockk<DownloadManager> {
            every { isChapterDownloaded(any(), any(), any(), any(), any()) } answers
                { firstArg<String>() == "Chapter 2" }
        }
        suspend fun listed() = filters.listed(GetUpdates(repository), downloads).first().map { it.chapterId }
        listed() shouldBe listOf(1L, 2L)
        filters.filterDownloaded.set(TriState.ENABLED_IS)
        listed() shouldBe listOf(2L)
        filters.filterDownloaded.set(TriState.ENABLED_NOT)
        listed() shouldBe listOf(1L)
    }
}
