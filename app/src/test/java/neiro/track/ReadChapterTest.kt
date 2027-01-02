package neiro.track

import eu.kanade.domain.track.interactor.TrackChapter
import eu.kanade.domain.track.store.DelayedTrackingStore
import eu.kanade.tachiyomi.data.track.BaseTracker
import eu.kanade.tachiyomi.data.track.TrackerManager
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import tachiyomi.domain.chapter.model.ReadingProgress
import tachiyomi.domain.track.interactor.GetTracks
import tachiyomi.domain.track.interactor.UpsertTrack
import tachiyomi.domain.track.model.Track
import tachiyomi.domain.track.model.TrackDate
import eu.kanade.tachiyomi.data.database.models.Track as DbTrack

/** A chapter read in the reader, sent by Mihon's own code. */
class ReadChapterTest {

    private val sent = ArrayList<Double>()
    private var stored: Track? = null

    /** The list has [there] chapters and [status], the app thinks [here]; then [chapter] is read. */
    private fun read(chapter: Double, here: Double, there: Double, status: Long = READING) = runBlocking {
        sent.clear()
        stored = null
        val link = Track(1, 1, 2, 7, 70, "", 0.0, here, 0, 0, READING, 0.0, "", null, null, false)
        val tracker = mockk<BaseTracker> {
            every { isLoggedIn } returns true
            every { supportsReadingDates } returns false
            every { supportsVolumes } returns false
            every { supportsFractionalChapters } returns false
            every { toTrackDate(any()) } answers { TrackDate.Moment(firstArg()) }
            coEvery { refresh(any()) } answers {
                firstArg<DbTrack>().apply {
                    last_chapter_read = there
                    this.status = status
                }
            }
            coEvery { update(any(), true) } answers {
                firstArg<DbTrack>().also { sent += it.last_chapter_read }
            }
        }
        val tracks = mockk<GetTracks> { coEvery { await(1) } returns listOf(link) }
        val upsert = mockk<UpsertTrack> { coEvery { await(any()) } answers { stored = firstArg() } }
        val trackers = mockk<TrackerManager> { every { get(2) } returns tracker }
        TrackChapter(tracks, trackers, upsert, mockk<DelayedTrackingStore>(relaxed = true))
            .await(mockk(), 1, ReadingProgress(null, chapter))
    }

    @Test
    fun `a list that is further stays as it is, and is taken over`() {
        read(chapter = 6.0, here = 5.0, there = 50.0, status = ON_HOLD)
        sent shouldBe emptyList()
        stored!!.lastReadChapter shouldBe 50.0
        stored!!.status shouldBe ON_HOLD
    }

    @Test
    fun `one that was set back goes on from there`() {
        read(chapter = 4.0, here = 21.0, there = 3.0)
        sent shouldBe listOf(4.0)
        stored!!.lastReadChapter shouldBe 4.0
    }

    private companion object {
        const val READING = 1L
        const val ON_HOLD = 3L
    }
}
