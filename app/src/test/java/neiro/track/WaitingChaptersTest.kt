package neiro.track

import androidx.core.content.edit
import eu.kanade.domain.track.store.DelayedTrackingStore
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import kotlinx.datetime.LocalDate
import neiro.series.FakeSharedPreferences
import org.junit.jupiter.api.Test
import tachiyomi.domain.track.model.TrackDate
import kotlin.time.Instant

/** The chapters still to send when the app is updated. */
class WaitingChaptersTest {

    @Test
    fun `those of 0_21_3_50 are read, with their days and without`() {
        val file = FakeSharedPreferences()
        file.edit {
            putFloat("1", 6f)
            putString("1_first_read", "2026-12-01")
            putString("1_last_read", "2026-12-20T20:43:07Z")
            // From before the days were kept
            putFloat("2", 10.3f)
        }
        val waiting =
            DelayedTrackingStore(mockk { every { getSharedPreferences("tracking_queue", any()) } returns file })

        waiting.getItems()
            .map { listOf(it.trackId, "${it.lastChapterRead}", it.firstReadDate, it.lastReadDate) }
            .shouldContainExactlyInAnyOrder(
                listOf(
                    1L,
                    "6.0",
                    TrackDate.Day(LocalDate(2026, 12, 1)),
                    TrackDate.Moment(Instant.parse("2026-12-20T20:43:07Z")),
                ),
                listOf(2L, "10.3", null, null),
            )

        // One further on goes over it and keeps the first day; once sent nothing of it is left
        waiting.add(1, 2.0, 7.0, TrackDate.Day(LocalDate(2026, 12, 21)))
        waiting.getItems().single { it.trackId == 1L }.let { it.lastChapterRead to it.firstReadDate }
            .let { (chapter, first) -> "$chapter $first" } shouldBe "7.0 2026-12-01"
        waiting.remove(1)
        waiting.remove(2)
        file.all.keys shouldBe emptySet()
    }
}
