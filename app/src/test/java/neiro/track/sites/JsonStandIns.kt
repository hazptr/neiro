package neiro.track.sites

import eu.kanade.tachiyomi.data.track.BaseTracker
import eu.kanade.tachiyomi.data.track.TrackerDependencies
import eu.kanade.tachiyomi.data.track.bangumi.Bangumi
import eu.kanade.tachiyomi.data.track.comick.Comick
import eu.kanade.tachiyomi.data.track.hikka.Hikka
import eu.kanade.tachiyomi.data.track.mangabaka.MangaBaka
import eu.kanade.tachiyomi.data.track.mangaupdates.MangaUpdates
import eu.kanade.tachiyomi.data.track.myanimelist.MyAnimeList
import eu.kanade.tachiyomi.data.track.trackerJson
import okhttp3.FormBody
import okhttp3.Request
import java.time.LocalDate
import java.time.ZoneOffset

internal class MyAnimeListStandIn : SiteStandIn("MyAnimeList") {
    override val onHold = MyAnimeList.ON_HOLD
    override val planned = MyAnimeList.PLAN_TO_READ

    override fun tracker(dependencies: TrackerDependencies): BaseTracker =
        MyAnimeList(dependencies, trackerJson).apply {
            saveCredentials("user", TOKEN)
            trackPreferences.trackToken(this).set(
                """{"refresh_token": "$TOKEN", "access_token": "$TOKEN", "expires_in": $LATE, "created_at": 0}""",
            )
        }

    override fun answer(request: Request): String? {
        val isEntry = request.url.encodedPath.endsWith("/my_list_status")
        return when {
            isEntry && request.method == "PUT" -> {
                val form = request.body as FormBody
                val sent = (0..<form.size).associate { form.name(it) to form.value(it) }
                val before = standing ?: Standing(0, volumes = 0)
                val status = if (sent["is_rereading"] == "true") {
                    MyAnimeList.REREADING
                } else {
                    WORDS.entries.first { it.value == sent["status"] }.key
                }
                entry(
                    before.copy(
                        status = status,
                        chapters = sent.getValue("num_chapters_read").toDouble(),
                        volumes = sent["num_volumes_read"]?.toInt() ?: before.volumes,
                        score = sent.getValue("score").toDouble(),
                        start = (sent["start_date"] ?: before.start)?.ifEmpty { null },
                        end = (sent["finish_date"] ?: before.end)?.ifEmpty { null },
                    ).also { standing = it },
                )
            }

            isEntry -> "{}"

            else -> """{"id": $ID, "num_volumes": ${Standing.VOLUMES}, "num_chapters": ${standing?.total ?: 0},
                "my_list_status": ${standing?.let(::entry)}}"""
        }
    }

    private fun entry(at: Standing) = """{"is_rereading": ${at.status == MyAnimeList.REREADING},
        "status": "${WORDS[at.status] ?: "reading"}", "num_chapters_read": ${at.chapters.toInt()},
        "num_volumes_read": ${at.volumes}, "score": ${at.score.toInt()},
        "start_date": ${at.start?.let { "\"$it\"" }}, "finish_date": ${at.end?.let { "\"$it\"" }}}"""

    private companion object {
        val WORDS = mapOf(
            MyAnimeList.READING to "reading",
            MyAnimeList.COMPLETED to "completed",
            MyAnimeList.ON_HOLD to "on_hold",
            MyAnimeList.DROPPED to "dropped",
            MyAnimeList.PLAN_TO_READ to "plan_to_read",
        )
    }
}

internal class BangumiStandIn : SiteStandIn("Bangumi") {
    override val onHold = Bangumi.ON_HOLD
    override val planned = Bangumi.PLAN_TO_READ

    override fun tracker(dependencies: TrackerDependencies): BaseTracker = Bangumi(dependencies, trackerJson).apply {
        saveCredentials("user", TOKEN)
        trackPreferences.trackToken(this).set(
            """{"access_token": "$TOKEN", "created_at": 0, "expires_in": $LATE, "refresh_token": "$TOKEN"}""",
        )
    }

    // Its numbers for the statuses are the app's
    override fun answer(request: Request): String? = if (request.method != "GET") {
        ""
    } else {
        standing?.let {
            """{"rate": ${it.score.toInt()}, "type": ${it.status}, "ep_status": ${it.chapters.toInt()},
                "vol_status": ${it.volumes}, "private": ${it.isPrivate},
                "subject": {"volumes": ${Standing.VOLUMES}, "eps": ${it.total ?: 0}}}"""
        }
    }
}

internal class MangaUpdatesStandIn : SiteStandIn("MangaUpdates") {
    override val onHold = MangaUpdates.ON_HOLD_LIST
    override val planned = MangaUpdates.WISH_LIST
    override val score = 7.0 to "7.0"

    override fun tracker(dependencies: TrackerDependencies): BaseTracker =
        MangaUpdates(dependencies, trackerJson).apply { saveCredentials("3", TOKEN) }

    override fun answer(request: Request): String? = when {
        request.method != "GET" -> "{}"

        request.url.encodedPath.endsWith("/rating") ->
            standing?.score?.takeIf { it > 0 }?.let { """{"rating": $it}""" }

        else -> standing?.let {
            """{"series": {"id": $ID, "title": "$TITLE"}, "list_id": ${it.status},
                "status": {"volume": ${it.volumes}, "chapter": ${it.chapters.toInt()}}}"""
        }
    }
}

internal class HikkaStandIn : SiteStandIn("Hikka") {
    override val onHold = Hikka.ON_HOLD
    override val planned = Hikka.PLAN_TO_READ

    override fun tracker(dependencies: TrackerDependencies): BaseTracker = Hikka(dependencies, trackerJson).apply {
        saveCredentials("3", TOKEN)
        trackPreferences.trackToken(this).set("""{"secret": "$TOKEN", "expiration": $LATE, "created": 0}""")
    }

    override fun answer(request: Request): String? {
        val isEntry = "/read/" in request.url.encodedPath
        return when {
            isEntry && request.method == "PUT" -> {
                val sent = request.json()
                val isRereading = sent.text("status") == "reading" && sent.text("rereads") != "0"
                val status = WORDS.entries.first { it.value == sent.text("status") }.key
                val now = Standing(
                    status = if (isRereading) Hikka.REREADING else status,
                    chapters = sent.text("chapters")!!.toDouble(),
                    total = standing?.total,
                    volumes = sent.text("volumes")!!.toInt(),
                    score = sent.text("score")!!.toDouble(),
                    start = sent.text("start_date"),
                    end = sent.text("end_date"),
                )
                standing = now
                entry(now)
            }

            isEntry -> standing?.let(::entry)

            else -> series()
        }
    }

    private fun entry(at: Standing) = """{"reference": "a", "note": "his own note", "updated": 1, "created": 1,
        "status": "${WORDS[at.status] ?: "reading"}", "chapters": ${at.chapters.toInt()}, "volumes": ${at.volumes},
        "rereads": ${if (at.status == Hikka.REREADING) 1 else 0}, "score": ${at.score.toInt()},
        "start_date": ${seconds(at.start)}, "end_date": ${seconds(at.end)}, "content": ${series()}}"""

    private fun series() = """{"data_type": "manga", "title_original": "$TITLE", "media_type": "manga",
        "chapters": ${standing?.total}, "volumes": ${Standing.VOLUMES}, "translated_ua": false, "status": "finished",
        "image": "", "scored_by": 0, "score": 0, "slug": "$ID"}"""

    private fun seconds(time: String?): Long? =
        time?.toLongOrNull() ?: time?.let { LocalDate.parse(it).atTime(8, 0).toEpochSecond(ZoneOffset.UTC) }

    private companion object {
        val WORDS = mapOf(
            Hikka.READING to "reading",
            Hikka.COMPLETED to "completed",
            Hikka.ON_HOLD to "on_hold",
            Hikka.DROPPED to "dropped",
            Hikka.PLAN_TO_READ to "planned",
        )
    }
}

internal class MangaBakaStandIn : SiteStandIn("MangaBaka") {
    override val onHold = MangaBaka.PAUSED
    override val planned = MangaBaka.PLAN_TO_READ
    override val score = 70.0 to "70"

    override fun tracker(dependencies: TrackerDependencies): BaseTracker = MangaBaka(dependencies, trackerJson).apply {
        saveCredentials("user", TOKEN)
        trackPreferences.trackToken(this).set(
            """{"access_token": "$TOKEN", "refresh_token": "$TOKEN", "expires_at": $LATE}""",
        )
    }

    override fun answer(request: Request): String? = when {
        request.method != "GET" -> "{}"

        "/my/library/" in request.url.encodedPath -> standing?.let {
            """{"data": {"state": "${WORDS[it.status]}",
                "start_date": ${time(it.start)}, "finish_date": ${time(it.end)},
                "is_private": ${it.isPrivate}, "progress_chapter": ${it.chapters}, "progress_volume": ${it.volumes},
                "rating": ${it.score.toInt().takeIf { score -> score > 0 }}}}"""
        }

        else -> """{"data": {"id": $ID, "cover": {"x250": {"x1": null}}, "authors": null, "artists": null,
            "description": null, "published": {"start_date": null}, "status": "completed", "type": "manga",
            "rating": null, "final_volume": "${Standing.VOLUMES}",
            "total_chapters": ${standing?.total?.let { "\"$it\"" }},
            "titles": [{"language": "en", "traits": [], "title": "$TITLE", "is_primary": true}]}}"""
    }

    private fun time(day: String?) = day?.let { "\"${it}T00:00:00.000Z\"" }

    private companion object {
        val WORDS = mapOf(
            MangaBaka.READING to "reading",
            MangaBaka.COMPLETED to "completed",
            MangaBaka.PAUSED to "paused",
            MangaBaka.PLAN_TO_READ to "plan_to_read",
            MangaBaka.REREADING to "rereading",
        )
    }
}

internal class ComickStandIn : SiteStandIn("Comick") {
    override val onHold = Comick.ON_HOLD
    override val planned = Comick.PLAN_TO_READ

    override fun tracker(dependencies: TrackerDependencies): BaseTracker = Comick(dependencies, trackerJson).apply {
        saveCredentials("user", TOKEN)
        trackPreferences.trackToken(this).set(
            """{"access_token": "$TOKEN", "expires_at": $LATE, "refresh_token": "$TOKEN", "scope": ""}""",
        )
    }

    // Its numbers for the statuses are the app's. It says nothing of how long a series is
    override fun answer(request: Request): String? = if (request.method != "GET") {
        "{}"
    } else {
        standing?.let {
            """{"data": {"hid": "AAAAAAAH", "title": "$TITLE", "status": ${it.status},
                "progress": {"number": "${it.chapters}"}, "rating": ${it.score}}}"""
        }
    }
}
