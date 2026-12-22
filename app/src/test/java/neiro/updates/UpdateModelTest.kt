package neiro.updates

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.TriState
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.model.MangaCover

class UpdateModelTest {

    private fun result(
        id: Long,
        source: Long = 1,
        status: SeriesStatus = SeriesStatus.Failed,
        detail: String? = "HTTP 403",
        failures: Int = 1,
    ) = SeriesResult(
        mangaId = id,
        title = "Title $id",
        cover = MangaCover(id, source, true, null, null),
        status = status,
        detail = detail,
        failures = failures,
    )

    @Test
    fun `failures group by source, then by error, the most first`() {
        val groups = UpdateModel.failures(
            listOf(
                result(1, source = 1, detail = "a"),
                result(2, source = 2, detail = "b"),
                result(4, source = 2, detail = "c"),
                result(3, source = 2, detail = "c"),
                result(5, source = 3, status = SeriesStatus.Skipped),
            ),
        )
        groups.map { it.sourceId to it.count } shouldBe listOf(2L to 3, 1L to 1)
        groups[0].errors.map { group -> group.error to group.series.map { it.mangaId } } shouldBe
            listOf("c" to listOf(3L, 4L), "b" to listOf(2L))
    }

    @Test
    fun `one error on several series of a source is the site's`() {
        UpdateModel.failures(listOf(result(1), result(2))).single().siteWide shouldBe false
        UpdateModel.failures(listOf(result(1), result(2), result(3))).single().siteWide shouldBe true
        UpdateModel.failures(listOf(result(1), result(2), result(3, detail = "x"))).single().siteWide shouldBe false
    }

    @Test
    fun `series keep failing from the third time`() {
        UpdateModel.keepFailing(
            listOf(
                result(1, failures = 2),
                result(2, failures = 3),
                result(3, failures = 5, status = SeriesStatus.Skipped),
            ),
        ).map { it.mangaId } shouldBe listOf(2L)
    }

    @Test
    fun `the report lists errors, their sources and series`() {
        val failures = UpdateModel.failures(
            listOf(
                result(1, 1, detail = "a"),
                result(2, 2, detail = "a"),
                result(3, 2, detail = "a"),
                result(4, 1, detail = null),
            ),
        )
        UpdateModel.report(failures, {
            "S$it"
        }, "Unknown") shouldBe """
            ! a
              # S1
                - Title 1
              # S2
                - Title 2
                - Title 3

            ! Unknown
              # S1
                - Title 4

        """.trimIndent()
    }

    @Test
    fun `skip reasons are stored by name, unknown ones as they are`() {
        SkipReason.stored("text of NotStarted") { res ->
            SkipReason.entries.first { it.mihon == res }.let { "text of ${it.name}" }
        } shouldBe "NotStarted"
        SkipReason.stored("something new") { "x" } shouldBe "something new"
        SkipReason.stored(null) { "x" } shouldBe null
        SkipReason.of("NotStarted") shouldBe SkipReason.NotStarted
        SkipReason.of("something new") shouldBe null
    }

    @Test
    fun `the filter shows or leaves out failed and skipped series`() {
        fun shown(failed: TriState, skipped: TriState) =
            UpdateFilter.Rules(failed, skipped, setOf(1), setOf(2)).let { rules -> (1L..3L).filter(rules::shows) }
        shown(TriState.DISABLED, TriState.DISABLED) shouldBe listOf(1L, 2L, 3L)
        shown(TriState.ENABLED_IS, TriState.DISABLED) shouldBe listOf(1L)
        shown(TriState.ENABLED_NOT, TriState.ENABLED_NOT) shouldBe listOf(3L)
        shown(TriState.DISABLED, TriState.ENABLED_IS) shouldBe listOf(2L)
    }

    private val ready = DeviceState(online = true, wifi = true, unmetered = true, charging = true, batteryLow = false)

    private fun next(dueAt: Long?, device: DeviceState = ready, interval: Int = 12, running: Boolean = false) =
        UpdateSchedule.next(interval, running, dueAt, now = 1000, emptySet()) { device }

    @Test
    fun `the next automatic update is off, ahead, due or waiting`() {
        next(2000, interval = 0) shouldBe NextUpdate.Off
        next(121_000) shouldBe NextUpdate.At(121_000, minutes = 2)
        next(500) shouldBe NextUpdate.Due
        next(null) shouldBe NextUpdate.Due
        next(null, running = true) shouldBe NextUpdate.Running
        next(500, ready.copy(online = false)) shouldBe NextUpdate.Waiting(HoldReason.NoNetwork)
        next(500, ready.copy(batteryLow = true)) shouldBe NextUpdate.Waiting(HoldReason.BatteryLow)
        // Not due yet: nothing is held back
        next(2000, ready.copy(online = false)) shouldBe NextUpdate.At(2000, minutes = 0)
    }

    @Test
    fun `only the restrictions chosen hold an update back`() {
        val mobile = ready.copy(wifi = false, unmetered = false, charging = false)
        UpdateSchedule.held(emptySet(), mobile) shouldBe null
        UpdateSchedule.held(setOf(LibraryPreferences.DEVICE_ONLY_ON_WIFI), mobile) shouldBe HoldReason.Wifi
        UpdateSchedule.held(setOf(LibraryPreferences.DEVICE_NETWORK_NOT_METERED), mobile) shouldBe HoldReason.Metered
        UpdateSchedule.held(setOf(LibraryPreferences.DEVICE_CHARGING), mobile) shouldBe HoldReason.Charging
    }
}
