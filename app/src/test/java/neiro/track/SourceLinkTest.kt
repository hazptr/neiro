package neiro.track

import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.data.track.model.TrackSearch
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaTracker
import java.io.IOException

class SourceLinkTest {

    private val entry = TrackSearch()
    private val getManga = mockk<GetManga> {
        coEvery { await(1) } returns
            Manga.create().copy(trackers = mapOf(MangaTracker.AniList to " 12 ", MangaTracker.NovelUpdates to "x"))
    }
    private val listEntry = mockk<ListEntry>(relaxed = true)
    private val link = SourceLink(getManga, listEntry)

    private fun tracker(trackerId: Long, find: () -> List<TrackSearch>) = mockk<Tracker> {
        every { id } returns trackerId
        every { name } returns "Tracker"
        coEvery { search(any()) } answers { find() }
    }

    @Test
    fun `the source's entry is looked up by its id and linked`() = runBlocking<Unit> {
        val tracker = tracker(2) { listOf(entry) }
        link.link(tracker, 1) shouldBe true
        coVerify(exactly = 1) { tracker.search("id:12") }
        coVerify(exactly = 1) { listEntry.link(tracker, entry, 1) }
    }

    @Test
    fun `an entry the tracker hasn't, or can't give, links nothing`() = runBlocking<Unit> {
        listOf(tracker(2) { emptyList() }, tracker(2) { throw IOException() }).forEach { tracker ->
            link.link(tracker, 1) shouldBe false
            coVerify(exactly = 0) { listEntry.link(any(), any(), any()) }
        }
    }

    @Test
    fun `an entry that couldn't be linked isn't said to be`() = runBlocking<Unit> {
        coEvery { listEntry.link(any(), any(), any()) } throws IOException()
        link.link(tracker(2) { listOf(entry) }, 1) shouldBe false
    }

    @Test
    fun `without an id for it a tracker is asked nothing`() = runBlocking<Unit> {
        listOf(1L, 6L, 1001L).forEach { id ->
            val tracker = tracker(id) { listOf(entry) }
            link.link(tracker, 1) shouldBe false
            coVerify(exactly = 0) { tracker.search(any()) }
        }
    }
}
