package neiro.track

import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.data.track.model.TrackSearch
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import neiro.series.FakeSeriesSettings
import neiro.series.FakeSharedPreferences
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaTracker
import tachiyomi.domain.track.model.Track
import java.io.IOException

class SourceLinkTest {

    private val entry = TrackSearch().apply { remote_id = 12 }
    private var ids = mapOf(MangaTracker.AniList to " 12 ", MangaTracker.NovelUpdates to "x")
    private var links = emptyList<Track>()
    private val getManga = mockk<GetManga> {
        coEvery { await(1) } answers { Manga.create().copy(id = 1, trackers = ids) }
    }
    private val listEntry = mockk<ListEntry>(relaxed = true)
    private val finder = TrackFinder(mockk(), mockk(), mockk(), mockk(), mockk(), mockk(), mockk(), mockk())
    private val identity = Tracking(
        db = mockk(relaxed = true),
        edits = mockk(),
        settings = FakeSeriesSettings(),
        preferences = AndroidPreferenceStore(FakeSharedPreferences()),
        trackers = emptyList(),
        scope = CoroutineScope(Dispatchers.Unconfined),
        tracks = mockk { coEvery { getTracksByMangaId(1) } answers { links } },
        catalog = mockk(),
        isHidden = { false },
    ).identity
    private val link = SourceLink(getManga, finder, identity, listEntry)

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
    fun `what a tracker finds for an id that can't be one of its own isn't the entry`() = runBlocking<Unit> {
        ids = mapOf(MangaTracker.AniList to "harbour")
        val words = tracker(2) { listOf(entry) }
        link.link(words, 1) shouldBe false
        coVerify(exactly = 0) { words.search(any()) }

        ids = mapOf(MangaTracker.AniList to "13")
        link.link(tracker(2) { listOf(entry) }, 1) shouldBe false
        coVerify(exactly = 0) { listEntry.link(any(), any(), any()) }
    }

    @Test
    fun `once the user linked another entry than the source names, its others aren't linked either`() =
        runBlocking<Unit> {
            ids = mapOf(MangaTracker.AniList to "1", MangaTracker.MyAnimeList to "12")
            links = listOf(Track(0, 1, 2, 7, null, "", 0.0, 0.0, 0, 0, 1, 0.0, "", null, null, false))
            link.link(tracker(1) { listOf(entry) }, 1) shouldBe false
            links = emptyList()
            link.link(tracker(1) { listOf(entry) }, 1) shouldBe true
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
