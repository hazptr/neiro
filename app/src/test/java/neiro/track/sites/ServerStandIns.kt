package neiro.track.sites

import eu.kanade.tachiyomi.data.track.BaseTracker
import eu.kanade.tachiyomi.data.track.TrackerDependencies
import eu.kanade.tachiyomi.data.track.kavita.Kavita
import eu.kanade.tachiyomi.data.track.kavita.OAuth
import eu.kanade.tachiyomi.data.track.kavita.SourceAuth
import eu.kanade.tachiyomi.data.track.komga.Komga
import eu.kanade.tachiyomi.data.track.suwayomi.Suwayomi
import eu.kanade.tachiyomi.data.track.trackerJson
import eu.kanade.tachiyomi.source.ConfigurableSource
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.source.sourcePreferences
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import kotlinx.serialization.json.jsonArray
import neiro.series.FakeSharedPreferences
import neiro.track.AnimePlanet
import okhttp3.Headers.Companion.headersOf
import okhttp3.Request
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager

/** A server of one's own, whose series come from a source that has its address. */
internal abstract class ServerStandIn(name: String, sourceId: Long) : SiteStandIn(name) {
    override val onHold: Long? = null
    override val planned: Long? = null
    override val score: Pair<Double, String>? = null

    final override val source: Source = mockk<HttpSource>(moreInterfaces = arrayOf(ConfigurableSource::class)) {
        every { id } returns sourceId
        every { baseUrl } returns HOME
        every { headers } returns headersOf()
        every { client } answers { this@ServerStandIn.client }
    }
    protected val sources = mockk<SourceManager> { coEvery { this@mockk.get(any()) } returns source }

    /** How many chapters are read and how many there are. */
    protected val read get() = standing!!.chapters.toInt()
    protected val all get() = standing!!.total!!

    protected fun readTo(chapter: Double) {
        standing = standing!!.copy(chapters = maxOf(standing!!.chapters, chapter.coerceAtMost(all.toDouble())))
    }

    protected companion object {
        const val HOME = "http://home:5000"
    }
}

internal class KomgaStandIn : ServerStandIn("Komga", 4508733312114627536L) {
    override val seriesUrl = "$HOME/api/v1/series/$ID"

    override fun tracker(dependencies: TrackerDependencies): BaseTracker {
        val manga = Manga.create().copy(id = 1, source = source.id, url = seriesUrl)
        val getManga = mockk<GetManga> { coEvery { await(1L) } returns manga }
        return Komga(dependencies, trackerJson, lazyOf(getManga), lazyOf(sources)).apply { loginNoop() }
    }

    override fun answer(request: Request): String? = when {
        request.method == "PUT" -> {
            readTo(request.json().text("lastBookNumberSortRead")!!.toDouble())
            ""
        }

        request.url.encodedPath.endsWith("/tachiyomi") ->
            """{$counts,
            "lastReadContinuousNumberSort": ${standing!!.chapters}, "maxNumberSort": $all}"""

        else ->
            """{"id": "$ID", "libraryId": "1", "name": "$TITLE", "created": null, "lastModified": null,
            "fileLastModified": "", $counts, "metadata": {"status": "ENDED", "created": null, "lastModified": null,
                "title": "$TITLE", "titleSort": "$TITLE", "summary": "", "summaryLock": false, "readingDirection": "",
                "readingDirectionLock": false, "publisher": "", "publisherLock": false, "ageRating": null,
                "ageRatingLock": false, "language": "", "languageLock": false, "genres": [], "genresLock": false,
                "tags": [], "tagsLock": false},
            "booksMetadata": {"authors": [], "releaseDate": null, "summary": "", "summaryNumber": "", "created": "",
                "lastModified": ""}}"""
    }

    private val counts get() = """"booksCount": $all, "booksReadCount": $read, "booksUnreadCount": ${all - read},
        "booksInProgressCount": 0"""
}

internal class KavitaStandIn : ServerStandIn("Kavita", 7266875667263635239L) {
    override val seriesUrl = "$HOME/api/Series/$ID"

    override fun tracker(dependencies: TrackerDependencies): BaseTracker =
        Kavita(dependencies, trackerJson, lazyOf(sources)).apply {
            loginNoop()
            authentications = OAuth(listOf(SourceAuth(1, "$HOME/api", TOKEN)))
        }

    override fun answer(request: Request): String? = when (request.url.pathSegments.last()) {
        "mark-chapter-until-as-read" -> {
            readTo(request.url.queryParameter("chapterNumber")!!.toDouble())
            "true"
        }

        "volumes" ->
            """[{"id": 1, "number": 0, "name": "", "pages": 0, "pagesRead": 0, "lastModified": "",
            "created": "", "seriesId": $ID, "chapters": [{"number": "$all"}]}]"""

        "latest-chapter" -> """{"number": "${standing!!.chapters}"}"""

        else -> """{"id": $ID, "name": "$TITLE", "pages": $all, "pagesRead": $read, "format": 1, "libraryId": 1}"""
    }
}

internal class SuwayomiStandIn : ServerStandIn("Suwayomi", 3100117499901280806L) {
    override val seriesUrl = "/manga/$ID"

    override fun tracker(dependencies: TrackerDependencies): BaseTracker {
        mockkStatic("eu.kanade.tachiyomi.source.ConfigurableSourceKt")
        every { any<ConfigurableSource>().sourcePreferences() } returns FakeSharedPreferences()
        return Suwayomi(dependencies, lazyOf(sources)).apply { loginNoop() }
    }

    override fun answer(request: Request): String? = when (request.operation()) {
        "SuwayomiGetManga" ->
            """{"data": {"manga": {"__typename": "MangaType", "description": null, "id": $ID,
            "status": "COMPLETED", "thumbnailUrl": null, "title": "$TITLE", "url": "/$ID",
            "chapters": {"totalCount": $all}, "latestReadChapter": {"chapterNumber": ${standing!!.chapters}},
            "unreadCount": ${all - read}}}}"""

        "SuwayomiGetMangaUnreadChapters" -> {
            val to = request.variables().text("chapterNumber")!!.toDouble().toInt().coerceAtMost(all)
            val chapters = (read + 1..to).joinToString { """{"id": ${100 + it}, "chapterNumber": $it}""" }
            """{"data": {"chapters": {"nodes": [$chapters]}}}"""
        }

        "SuwayomiMarkChaptersRead" -> {
            readTo((request.variables().getValue("chapters").jsonArray.size + read).toDouble())
            """{"data": {"updateChapters": {"__typename": "UpdateChaptersPayload"}}}"""
        }

        "SuwayomiUpdateMangaProgress" -> """{"data": {"trackProgress": {"__typename": "TrackProgressPayload"}}}"""

        else -> null
    }
}

/** Anime-Planet has pages instead of an API: its form for the list, and an address for each change. */
internal class AnimePlanetStandIn : SiteStandIn("Anime-Planet") {
    override val onHold = AnimePlanet.STALLED
    override val planned = AnimePlanet.WANT_TO_READ
    override val score = 3.5 to "3.5 ★"

    override fun tracker(dependencies: TrackerDependencies): BaseTracker =
        AnimePlanet(dependencies, trackerJson, mockk(relaxed = true)).apply { saveCredentials("user", TOKEN) }

    override fun answer(request: Request): String? {
        val (action, _, _, value) = request.url.pathSegments.drop(2)
        val now = standing
        if (action == "status" && value.toLong() == AnimePlanet.READ && now != null && now.total == null) {
            return """{"success": false, "error": "Not finished yet"}"""
        }
        when (action) {
            "get" -> return form()

            "status" -> standing = value.toLong().takeIf { it > 0 }?.let { status ->
                val entry = (now ?: Standing(status, volumes = 0)).copy(status = status)
                when (status) {
                    AnimePlanet.READ -> entry.copy(chapters = entry.total!!.toDouble())
                    AnimePlanet.WANT_TO_READ, AnimePlanet.WONT_READ -> entry.copy(chapters = 0.0)
                    else -> entry
                }
            }

            "update" -> standing = now!!.copy(chapters = value.toDouble())

            "rate" -> standing = now!!.copy(score = value.toDouble())
        }
        return """{"success": true, "amountRead": ${standing?.chapters?.toInt()}}"""
    }

    // A series it doesn't know the end of can't be Read
    private fun form(): String {
        val at = standing
        val statuses = listOfNotNull(2, 3, 4, 5, 6, if (at != null && at.total == null) null else 1).joinToString("") {
            """<option value="$it"${if (at?.status == it.toLong()) " selected" else ""}></option>"""
        }
        return """<form class="myListBar" data-id="$ID" data-mode="manga">
            <select class="changeStatus">$statuses</select>
            <select data-eps="${Standing.VOLUMES}" class="volumes"></select>
            <select data-eps="${at?.total ?: Standing.TOTAL}" class="chapters">
            <option value="${at?.chapters?.toInt() ?: 0}" selected></option></select>
            <div class="rateme" name="${at?.score ?: 0}"></div></form>"""
    }
}
