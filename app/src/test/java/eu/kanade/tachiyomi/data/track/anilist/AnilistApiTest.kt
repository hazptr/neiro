package eu.kanade.tachiyomi.data.track.anilist

import eu.kanade.tachiyomi.KIRITIMATI
import eu.kanade.tachiyomi.data.track.FakeTrackerServer
import eu.kanade.tachiyomi.data.track.timeZoneContext
import eu.kanade.tachiyomi.data.track.trackedEntry
import eu.kanade.tachiyomi.data.track.trackerJson
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.jsonObject
import okio.Buffer
import org.junit.jupiter.api.Test
import tachiyomi.domain.track.model.TrackDate

class AnilistApiTest {

    private val startDate = TrackDate.Day(LocalDate(2026, 12, 20))
    private val finishDate = TrackDate.Day(LocalDate(2026, 12, 24))

    @Test
    fun `sends reading dates as days`() = runTest {
        val server = FakeTrackerServer { UPDATED }

        val _ = api(server).updateLibManga(entry(startDate, finishDate))

        server.sentVariable("startedAt") shouldBe json("""{"year": 2026, "month": 12, "day": 20}""")
        server.sentVariable("completedAt") shouldBe json("""{"year": 2026, "month": 12, "day": 24}""")
    }

    @Test
    fun `sends missing reading dates as empty, which removes them`() = runTest {
        val server = FakeTrackerServer { UPDATED }

        val _ = api(server).updateLibManga(entry())

        server.sentVariable("startedAt") shouldBe json("{}")
        server.sentVariable("completedAt") shouldBe json("{}")
    }

    @Test
    fun `reads reading dates as days`() = runTest {
        val server = FakeTrackerServer {
            found("""{"year": 2026, "month": 12, "day": 20}""", """{"year": 2026, "month": 12, "day": 24}""")
        }

        val track = api(server).findLibManga(entry(), userId = 1)!!

        track.started_reading_date shouldBe startDate
        track.finished_reading_date shouldBe finishDate
    }

    @Test
    fun `a year alone is a date, and isn't sent back`() = runTest {
        val server = FakeTrackerServer { request ->
            val body = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
            if ("UpdateManga" in body) UPDATED else found(YEAR, """{"year": 2020, "month": 5, "day": null}""")
        }
        val api = api(server)

        val track = api.findLibManga(entry(), userId = 1)!!
        track.started_reading_date shouldBe TrackDate.Day(LocalDate(2019, 1, 1))
        track.finished_reading_date shouldBe TrackDate.Day(LocalDate(2020, 5, 1))
        track.last_chapter_read = 2.0
        val _ = api.updateLibManga(track)

        server.sentVariable("startedAt") shouldBe null
        server.sentVariable("completedAt") shouldBe null

        track.finished_reading_date = finishDate
        val _ = api.updateLibManga(track)

        server.sentVariable("startedAt") shouldBe null
        server.sentVariable("completedAt") shouldBe json("""{"year": 2026, "month": 12, "day": 24}""")
    }

    private fun api(server: FakeTrackerServer): AnilistApi {
        return AnilistApi(2, server.client, mockk(), timeZoneContext(KIRITIMATI))
    }

    private fun entry(startDate: TrackDate? = null, finishDate: TrackDate? = null) =
        trackedEntry(Anilist.READING, startDate, finishDate)

    private fun FakeTrackerServer.sentVariable(name: String) = lastJson["variables"]!!.jsonObject[name]

    private fun json(text: String) = trackerJson.parseToJsonElement(text)

    private companion object {
        const val YEAR = """{"year": 2019, "month": null, "day": null}"""
        const val UPDATED = """{"data": {"SaveMediaListEntry": {"__typename": "MediaList", "id": 5}}}"""

        fun found(startedAt: String, completedAt: String) =
            """{"data": {"Page": {"__typename": "Page", "mediaList": [{"__typename": "MediaList", "id": 5,
                "status": "CURRENT", "scoreRaw": 0.0, "progress": 1, "private": false,
                "startedAt": $startedAt, "completedAt": $completedAt,
                "media": {"__typename": "Media", "id": 7, "staff": null, "title": {"userPreferred": "Title"},
                    "coverImage": null, "format": "MANGA", "countryOfOrigin": "JP", "status": "RELEASING",
                    "chapters": 9, "description": null, "startDate": null, "averageScore": null}}]}}}"""
    }
}
