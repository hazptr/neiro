package neiro.track

import io.kotest.assertions.throwables.shouldThrow
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import tachiyomi.domain.track.interactor.GetTracks
import tachiyomi.domain.track.repository.TrackRepository

class WaitingProgressTest {
    @Test
    fun `a worker that is replaced doesn't take the tracks of what waits for gone`() = runTest {
        val tracks = GetTracks(mockk<TrackRepository> { coEvery { getTrackById(1) } throws CancellationException() })
        shouldThrow<CancellationException> { tracks.awaitOne(1) }
    }
}
