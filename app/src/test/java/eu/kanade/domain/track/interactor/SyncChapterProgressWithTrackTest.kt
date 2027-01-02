package eu.kanade.domain.track.interactor

import eu.kanade.tachiyomi.data.track.EnhancedTracker
import eu.kanade.tachiyomi.data.track.Tracker
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import mihon.core.common.MangaOrdinal
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ChapterUpdate
import tachiyomi.domain.track.model.Track

class SyncChapterProgressWithTrackTest {

    @Test
    fun `a chapter without a number isn't read because the server is further`() = runTest {
        val tracker = mockk<Tracker>(relaxed = true, moreInterfaces = arrayOf(EnhancedTracker::class))
        // -2 is what older versions stored for none
        val chapters = listOf("-2", "1", "2", "3").mapIndexed { id, number ->
            Chapter.create().copy(id = id.toLong(), number = MangaOrdinal(number))
        }
        val marked = slot<List<ChapterUpdate>>()
        SyncChapterProgressWithTrack(
            updateChapter = mockk { coEvery { awaitAll(capture(marked)) } returns Unit },
            upsertTrack = mockk(relaxed = true),
            getChaptersByMangaId = mockk { coEvery { await(1) } returns chapters },
        ).await(1, Track(1, 1, 6, 5, null, "", 0.0, 2.0, 0, 3, 1, 0.0, "", null, null, false), tracker)
        marked.captured.map { it.id } shouldBe listOf(1L, 2L)
    }
}
