package neiro.track

import eu.kanade.tachiyomi.data.database.models.Track
import io.kotest.matchers.shouldBe
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Test
import tachiyomi.domain.track.model.TrackDate
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/** Whether an entry is still as it was put on the list. */
class AddedTest {

    private val now = Instant.parse("2026-12-31T12:00:00Z")

    private fun entry(change: Track.() -> Unit = {}) = Track.create(2).apply {
        status = 1
        last_chapter_read = 7.5
        started_reading_date = day(2026, 12, 1)
        change()
    }

    private fun day(year: Int, month: Int, day: Int) = TrackDate.Day(LocalDate(year, month, day))

    private fun isUntouched(place: Double = 7.5, change: Track.() -> Unit = {}) =
        Added.of(entry(), place = 7.5, now).isUntouched(entry(change), place)

    @Test
    fun `it is as long as he does nothing, however the site rounds`() {
        isUntouched() shouldBe true
        isUntouched { last_chapter_read = 7.0 } shouldBe true
        isUntouched { started_reading_date = TrackDate.Moment(Instant.parse("2026-12-01T20:00:00Z")) } shouldBe true
        // Not every site has dates, and some set one by themselves
        isUntouched { started_reading_date = null } shouldBe true
        isUntouched { finished_reading_date = TrackDate.Moment(now + 1.hours) } shouldBe true
        // Marked as unread here
        isUntouched(place = 3.0) shouldBe true
    }

    @Test
    fun `one put there before volumes were sent has none`() {
        val old = """{"place":7.5,"status":1,"chapter":7,"score":0.0,"isPrivate":true,"started":1,"finished":2}"""
        Json.decodeFromString<Added>(old).volume shouldBe 0
    }

    @Test
    fun `anything he did tells`() {
        isUntouched(place = 8.0) shouldBe false
        isUntouched { status = 2 } shouldBe false
        isUntouched { last_chapter_read = 6.0 } shouldBe false
        isUntouched { last_volume_read = 3.0 } shouldBe false
        isUntouched { score = 8.0 } shouldBe false
        isUntouched { private = true } shouldBe false
        isUntouched { started_reading_date = day(2020, 5, 1) } shouldBe false
        isUntouched { finished_reading_date = day(2025, 1, 1) } shouldBe false
    }
}
