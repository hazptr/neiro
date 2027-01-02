package neiro.track.sites

import eu.kanade.tachiyomi.data.track.BaseTracker
import eu.kanade.tachiyomi.data.track.TrackerDependencies
import eu.kanade.tachiyomi.data.track.anilist.Anilist
import eu.kanade.tachiyomi.data.track.kitsu.Kitsu
import eu.kanade.tachiyomi.data.track.shikimori.Shikimori
import eu.kanade.tachiyomi.data.track.trackerJson
import okhttp3.Request

internal class AniListStandIn : SiteStandIn("AniList") {
    override val onHold = Anilist.ON_HOLD
    override val planned = Anilist.PLAN_TO_READ
    override val score = 70.0 to "7"

    override fun tracker(dependencies: TrackerDependencies): BaseTracker = Anilist(dependencies, trackerJson).apply {
        saveCredentials("3", TOKEN)
        trackPreferences.trackToken(this).set("""{"access_token": "$TOKEN", "expires": ${LATE * 1000}}""")
    }

    override fun answer(request: Request): String? = when (request.operation()) {
        "AniListGetLibManga" -> """{"data": {"Page": {"mediaList": [${standing?.let(::entry).orEmpty()}]}}}"""
        "AniListAddManga", "AniListUpdateManga" -> """{"data": {"SaveMediaListEntry": {"id": 5}}}"""
        "AniListDeleteManga" -> """{"data": {"DeleteMediaListEntry": {"deleted": true}}}"""
        else -> null
    }

    private fun entry(at: Standing) = """{"id": 5, "status": "${WORDS[at.status]}", "scoreRaw": ${at.score},
        "progress": ${at.chapters.toInt()}, "progressVolumes": ${at.volumes}, "private": ${at.isPrivate},
        "startedAt": ${date(at.start)}, "completedAt": ${date(at.end)},
        "media": {"__typename": "Media", "id": $ID, "staff": {"edges": []}, "title": {"userPreferred": "$TITLE"},
            "coverImage": null, "format": "MANGA", "countryOfOrigin": "JP", "status": "FINISHED",
            "volumes": ${Standing.VOLUMES}, "chapters": ${at.total}, "description": null,
            "startDate": ${date(null)}, "averageScore": null}}"""

    private fun date(day: String?): String {
        val (year, month, date) = day?.split('-')?.map { it.toInt() } ?: listOf(null, null, null)
        return """{"year": $year, "month": $month, "day": $date}"""
    }

    private companion object {
        val WORDS = mapOf(
            Anilist.READING to "CURRENT",
            Anilist.COMPLETED to "COMPLETED",
            Anilist.ON_HOLD to "PAUSED",
            Anilist.PLAN_TO_READ to "PLANNING",
            Anilist.REREADING to "REPEATING",
        )
    }
}

internal class KitsuStandIn : SiteStandIn("Kitsu") {
    override val onHold = Kitsu.ON_HOLD
    override val planned = Kitsu.PLAN_TO_READ
    override val score = 14.0 to "7"

    override fun tracker(dependencies: TrackerDependencies): BaseTracker = Kitsu(dependencies, trackerJson).apply {
        saveCredentials("user", "3")
        trackPreferences.trackToken(this).set(
            """{"access_token": "$TOKEN", "created_at": 0, "expires_in": $LATE, "refresh_token": "$TOKEN"}""",
        )
    }

    override fun answer(request: Request): String? = when (request.operation()) {
        "KitsuFindLibManga" -> """{"data": {"findMangaById": {"__typename": "Manga", "id": "$ID",
            "titles": {"preferred": "$TITLE"}, "chapterCount": ${standing?.total}, "volumeCount": ${Standing.VOLUMES},
            "staff": {"nodes": []}, "posterImage": null, "description": {}, "status": "FINISHED", "subtype": "MANGA",
            "startDate": null, "slug": "little-nemo", "averageRating": null,
            "myLibraryEntry": ${standing?.let(::entry)}}}}"""

        "KitsuAddLibManga" -> """{"data": {"libraryEntry": {"create": $SAVED}}}"""

        "KitsuUpdateLibManga" -> """{"data": {"libraryEntry": {"update": $SAVED}}}"""

        "KitsuDeleteLibEntry" -> """{"data": {"libraryEntry": {"delete": $SAVED}}}"""

        else -> null
    }

    private fun entry(at: Standing) = """{"id": "5", "private": ${at.isPrivate}, "progress": ${at.chapters.toInt()},
        "volumesOwned": 0, "rating": ${at.score.toInt().takeIf { it > 0 }}, "status": "${WORDS[at.status]}",
        "startedAt": ${time(at.start)}, "finishedAt": ${time(at.end)}}"""

    private fun time(day: String?) = day?.let { "\"${it}T08:00:00.000Z\"" }

    private companion object {
        const val SAVED = """{"errors": null, "libraryEntry": {"id": "5"}}"""
        val WORDS = mapOf(
            Kitsu.READING to "CURRENT",
            Kitsu.COMPLETED to "COMPLETED",
            Kitsu.ON_HOLD to "ON_HOLD",
            Kitsu.PLAN_TO_READ to "PLANNED",
        )
    }
}

internal class ShikimoriStandIn : SiteStandIn("Shikimori") {
    override val onHold = Shikimori.ON_HOLD
    override val planned = Shikimori.PLAN_TO_READ

    override fun tracker(dependencies: TrackerDependencies): BaseTracker = Shikimori(dependencies, trackerJson).apply {
        saveCredentials("3", TOKEN)
        trackPreferences.trackToken(this).set(
            """{"access_token": "$TOKEN", "created_at": 0, "expires_in": $LATE, "refresh_token": "$TOKEN"}""",
        )
    }

    override fun answer(request: Request): String? = when {
        request.operation() == "ShikimoriGetLibManga" -> """{"data": {"mangas": [{"id": "$ID",
            "url": "$seriesUrl", "name": "$TITLE", "volumes": ${Standing.VOLUMES}, "chapters": ${standing?.total ?: 0},
            "userRate": ${standing?.let(::entry)}}]}}"""

        "/api/v2/user_rates" in request.url.encodedPath -> """{"id": 5}"""

        else -> null
    }

    private fun entry(at: Standing) = """{"id": "5", "chapters": ${at.chapters.toInt()}, "volumes": ${at.volumes},
        "status": "${WORDS[at.status]}", "score": ${at.score.toInt()}}"""

    private companion object {
        val WORDS = mapOf(
            Shikimori.READING to "watching",
            Shikimori.COMPLETED to "completed",
            Shikimori.ON_HOLD to "on_hold",
            Shikimori.PLAN_TO_READ to "planned",
            Shikimori.REREADING to "rewatching",
        )
    }
}
