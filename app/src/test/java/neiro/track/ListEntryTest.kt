package neiro.track

import android.net.Uri
import android.webkit.CookieManager
import eu.kanade.domain.track.service.DelayedTrackingUpdateWorker
import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.data.track.TrackerDependencies
import eu.kanade.tachiyomi.data.track.anilist.Anilist
import eu.kanade.tachiyomi.data.track.anilist.dto.ALOAuth
import eu.kanade.tachiyomi.data.track.bangumi.Bangumi
import eu.kanade.tachiyomi.data.track.bangumi.dto.BGMOAuth
import eu.kanade.tachiyomi.data.track.comick.Comick
import eu.kanade.tachiyomi.data.track.comick.dto.ComickOAuth
import eu.kanade.tachiyomi.data.track.hikka.Hikka
import eu.kanade.tachiyomi.data.track.hikka.dto.HKOAuth
import eu.kanade.tachiyomi.data.track.kitsu.Kitsu
import eu.kanade.tachiyomi.data.track.kitsu.dto.KitsuOAuth
import eu.kanade.tachiyomi.data.track.mangabaka.MangaBaka
import eu.kanade.tachiyomi.data.track.mangabaka.dto.MangaBakaOAuth
import eu.kanade.tachiyomi.data.track.mangaupdates.MangaUpdates
import eu.kanade.tachiyomi.data.track.model.TrackSearch
import eu.kanade.tachiyomi.data.track.myanimelist.MyAnimeList
import eu.kanade.tachiyomi.data.track.myanimelist.dto.MALOAuth
import eu.kanade.tachiyomi.data.track.shikimori.Shikimori
import eu.kanade.tachiyomi.data.track.shikimori.dto.SMOAuth
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import mihon.core.common.MangaOrdinal
import neiro.network.FailedAnswers
import neiro.network.Refused
import neiro.series.FakeSharedPreferences
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.history.model.History
import tachiyomi.domain.track.model.Track
import tachiyomi.domain.track.model.TrackDate
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant
import eu.kanade.tachiyomi.data.database.models.Track as DbTrack

/** Every tracker's own code against answers of its site: what is on the user's list isn't written to. */
class ListEntryTest {

    private val requests = ArrayList<Pair<Request, String>>()
    private var answer: (HttpUrl) -> Pair<Int, String> = { 500 to "" }

    private val client = OkHttpClient.Builder().addInterceptor(
        Interceptor { chain ->
            val request = chain.request()
            requests += request to Buffer().also { request.body?.writeTo(it) }.readUtf8()
            val (code, body) = answer(request.url)
            Response.Builder().request(
                request,
            ).protocol(Protocol.HTTP_1_1).code(code).message("").body(body.toResponseBody()).build()
        },
    ).build()

    private val dependencies = TrackerDependencies(
        context = mockk(relaxed = true),
        trackPreferences = TrackPreferences(AndroidPreferenceStore(FakeSharedPreferences())),
        networkHelper = lazy { mockk { every { client } returns this@ListEntryTest.client } },
        addTracks = lazy { mockk() },
        upsertTrack = lazy { mockk() },
    )
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }
    private val later = (Clock.System.now() + 30.days).epochSeconds

    private val stored = ArrayList<Track>()
    private val read = listOf(1 to true, 2 to true, 2 to false, 3 to true, 4 to false, 5 to true)
    private val listEntry = ListEntry(
        tracks = mockk {
            coEvery { getTracksByMangaId(1) } answers { stored }
            coEvery { upsert(any()) } answers { stored += firstArg<Track>() }
        },
        getChapters = mockk {
            coEvery { await(1, any()) } returns
                read.map { (number, read) ->
                    Chapter.create().copy(number = MangaOrdinal.parse("$number"), read = read)
                }
        },
        getHistory = mockk {
            coEvery { await(1) } returns listOf(History.create().copy(readAt = Instant.fromEpochMilliseconds(DAY)))
        },
    )

    /** A tracker, what its site says of an entry on hold, and of one that isn't on the list. */
    private class Case(
        val tracker: Tracker,
        val onHold: Long,
        val listed: (HttpUrl) -> Pair<Int, String>,
        val none: Pair<Int, String>,
    )

    private val media = """"id":7,"title":{"userPreferred":"Harbour"},"staff":null,"coverImage":null,"format":"MANGA",
        "countryOfOrigin":"JP","status":"RELEASING","chapters":null,"description":null,"startDate":null,"averageScore":null,
        "__typename":"Media""""
    private val kitsuManga = """"__typename":"Manga","id":"7","titles":{"preferred":"Harbour"},"chapterCount":null,
        "staff":{"nodes":[]},"posterImage":null,"description":{},"status":"CURRENT","subtype":"MANGA","startDate":null,
        "slug":"harbour","averageRating":null"""

    private fun cases(): List<Case> = listOf(
        Case(
            Anilist(dependencies, json).apply {
                saveCredentials("3", "token")
                saveOAuth(ALOAuth("token"))
            },
            Anilist.ON_HOLD,
            {
                200 to """{"data":{"Page":{"mediaList":[{"id":70,"status":"PAUSED","scoreRaw":80.0,"progress":12,
                    "private":true,"startedAt":null,"completedAt":null,"media":{$media}}]}}}"""
            },
            200 to """{"data":{"Page":{"mediaList":[]}}}""",
        ),
        Case(
            Kitsu(dependencies, json).apply {
                saveCredentials("me", "3")
                saveToken(KitsuOAuth("token", later, 0, "again"))
            },
            Kitsu.ON_HOLD,
            {
                200 to
                    """{"data":{"findMangaById":{$kitsuManga,"myLibraryEntry":{"id":"70","private":true,"progress":12,
                    "rating":80,"status":"ON_HOLD","startedAt":null,"finishedAt":null}}}}"""
            },
            200 to """{"data":{"findMangaById":{$kitsuManga,"myLibraryEntry":null}}}""",
        ),
        Case(
            Shikimori(dependencies, json).apply { saveToken(SMOAuth("token", later, 0, "again")) },
            Shikimori.ON_HOLD,
            {
                200 to """{"data":{"mangas":[{"id":"7","url":"u","name":"Harbour","volumes":0,"chapters":0,
                    "userRate":{"id":"70","volumes":0,"chapters":12,"status":"on_hold","score":80}}]}}"""
            },
            200 to
                """{"data":{"mangas":[{"id":"7","url":"u","name":"Harbour","volumes":0,"chapters":0,"userRate":null}]}}""",
        ),
        Case(
            MyAnimeList(dependencies, json).apply { saveOAuth(MALOAuth("again", "token", 0, later)) },
            MyAnimeList.ON_HOLD,
            {
                200 to """{"num_chapters":0,"my_list_status":{"is_rereading":false,"status":"on_hold",
                    "num_chapters_read":12,"score":80}}"""
            },
            200 to """{"num_chapters":0}""",
        ),
        Case(
            Bangumi(dependencies, json).apply {
                saveCredentials("me", "token")
                saveToken(BGMOAuth("token", later, 0, "again"))
            },
            Bangumi.ON_HOLD,
            { 200 to """{"rate":80,"type":4,"ep_status":12,"private":true}""" },
            404 to "{}",
        ),
        Case(
            MangaUpdates(dependencies, json).apply { saveCredentials("me", "token") },
            ON_HOLD_LIST,
            { url ->
                200 to if ("rating" in url.encodedPath) {
                    """{"rating":80.0}"""
                } else {
                    """{"list_id":$ON_HOLD_LIST,"status":{"chapter":12}}"""
                }
            },
            404 to "{}",
        ),
        Case(
            MangaBaka(dependencies, json).apply { saveToken(MangaBakaOAuth("token", "again", later)) },
            MangaBaka.PAUSED,
            { url ->
                200 to if ("library" in url.encodedPath) {
                    """{"data":{"state":"paused","is_private":true,"progress_chapter":12,"rating":80}}"""
                } else {
                    """{"data":{"id":7,"cover":{"x250":{}},"published":{},"status":"releasing","type":"manga"}}"""
                }
            },
            404 to "{}",
        ),
        Case(
            Comick(dependencies, json).apply { saveToken(ComickOAuth("token", later, "again", "")) },
            Comick.ON_HOLD,
            {
                200 to
                    """{"data":{"hid":"AAAAAAAH","title":"Harbour","status":3,"progress":{"number":"12"},"rating":80}}"""
            },
            404 to "{}",
        ),
        Case(
            Hikka(dependencies, json).apply { saveOAuth(HKOAuth("token", later, 0)) },
            Hikka.ON_HOLD,
            { url ->
                200 to if ("read" in url.encodedPath) {
                    """{"reference":"r","updated":0,"created":0,"status":"on_hold","chapters":12,"volumes":0,"rereads":0,
                        "score":80}"""
                } else {
                    """{"data_type":"manga","title_original":"Harbour","media_type":"manga","translated_ua":false,
                        "status":"ongoing","image":"","scored_by":0,"score":7.5,"slug":"harbour"}"""
                }
            },
            404 to "{}",
        ),
        Case(
            AnimePlanet(dependencies, json, mockk(relaxed = true)).apply { saveCredentials("me", "token") },
            AnimePlanet.STALLED,
            { 200 to animePlanetForm(AnimePlanet.STALLED) },
            200 to animePlanetForm(0),
        ),
    )

    private fun animePlanetForm(status: Long) = """<form class="myListBar" data-id="7"><select class="changeStatus">
        <option value="$status" ${if (status != 0L) "selected" else ""}></option></select>
        <select class="chapters" data-eps="90"><option value="12" selected></option></select>
        <div class="rateme" name="80"></div></form>"""

    private fun entry(tracker: Tracker) = TrackSearch.create(tracker.id).apply {
        remote_id = 7
        title = "Harbour"
        tracking_url = "https://site/manga/harbour"
        // What a search gives: everyone's rating
        score = 7.5
    }

    /** GraphQL asks by POST too. */
    private fun writes() = requests.filter { (request, body) -> request.method != "GET" && "query " !in body }

    @BeforeEach
    fun setUp() {
        mockkStatic(Uri::class)
        every { Uri.parse(any()) } answers { uri(firstArg<String>().toHttpUrl()) }
    }

    private fun uri(url: HttpUrl): Uri = mockk {
        every { this@mockk.toString() } returns url.toString()
        every { buildUpon() } answers {
            val built = url.newBuilder()
            mockk builder@{
                every { appendPath(any()) } answers {
                    built.addPathSegment(firstArg())
                    this@builder
                }
                every { appendQueryParameter(any(), any()) } answers {
                    built.addQueryParameter(firstArg(), secondArg())
                    this@builder
                }
                every { build() } answers { uri(built.build()) }
            }
        }
    }

    @Test
    fun `an entry on the user's list is linked as it is`() = runBlocking<Unit> {
        cases().forEach { case ->
            withClue(case.tracker.name) {
                stored.clear()
                requests.clear()
                answer = case.listed
                listEntry.link(case.tracker, entry(case.tracker), 1)
                writes().shouldBeEmpty()
                val track = stored.single()
                listOf(track.status, track.lastReadChapter, track.score) shouldBe listOf(case.onHold, 12.0, 80.0)
                track.title shouldBe "Harbour"
                track.remoteId shouldBe 7
                // Read on from there it stays private
                track.private shouldBe case.tracker.supportsPrivateTracking
            }
        }
    }

    @Test
    fun `dates that weren't changed here aren't sent`() = runBlocking<Unit> {
        val aniList = cases().first { it.tracker is Anilist }
        val mal = cases().first { it.tracker is MyAnimeList }
        fun answerWith(case: Case, start: String?) {
            answer = { url ->
                when {
                    case.tracker is MyAnimeList && url.encodedPath.endsWith("my_list_status") -> 200 to malStatus(null)

                    case.tracker is MyAnimeList -> 200 to """{"num_chapters":0,"my_list_status":${malStatus(start)}}"""

                    "mutation" in requests.last().second -> 200 to """{"data":{"SaveMediaListEntry":{"id":70}}}"""

                    else ->
                        200 to
                            case.listed(url).second.replace("\"startedAt\":null", "\"startedAt\":${start ?: "null"}")
                }
            }
        }
        listOf(
            Triple(aniList, """{"year":2020,"month":null,"day":null}""", "startedAt\":"),
            Triple(mal, "2020", "start_date="),
        ).forEach { (case, year, field) ->
            withClue(case.tracker.name) {
                suspend fun sent(change: DbTrack.() -> Unit): String {
                    requests.clear()
                    val entry = entry(case.tracker).apply { started_reading_date = case.tracker.day(1) }
                    ListEntry.readList(case.tracker, entry) shouldBe true
                    case.tracker.update(entry.apply(change))
                    return writes().single().second
                }
                answerWith(case, year)
                sent { score = 90.0 } shouldNotContain field
                sent { started_reading_date = case.tracker.day(5) } shouldContain field
                // Taken away there, it isn't put back
                answerWith(case, null)
                sent { score = 90.0 } shouldNotContain field
            }
        }
    }

    private fun hikkaRead(note: String?, volumes: Int, rereads: Int, start: Long?, end: Long?) = 200 to
        """{"reference":"r","note":${note?.let {
            "\"$it\""
        }},"updated":0,"created":0,"status":"reading","chapters":12,
            "volumes":$volumes,"rereads":$rereads,"score":8,"start_date":$start,"end_date":$end}"""

    @Test
    fun `Hikka keeps what the user has there beside the progress`() = runBlocking<Unit> {
        val case = cases().first { it.tracker is Hikka }
        var there = hikkaRead("Lent to Ann", volumes = 3, rereads = 2, start = 86_400, end = null)
        answer = { url -> if ("read" in url.encodedPath) there else case.listed(url) }
        val entry = entry(case.tracker)
        suspend fun sent(change: DbTrack.() -> Unit): Map<String, JsonElement> {
            requests.clear()
            case.tracker.update(entry.apply(change), didReadChapter = true)
            return Json.parseToJsonElement(writes().single().second).jsonObject
        }
        ListEntry.readList(case.tracker, entry) shouldBe true
        sent { last_chapter_read = 13.0 } shouldBe Json.parseToJsonElement(
            """{"note":"Lent to Ann","chapters":13,"volumes":3,"rereads":2,"score":8,"status":"reading",
                "start_date":86400,"end_date":null}""",
        ).jsonObject

        // Changed on the site since the app last saw it
        there = hikkaRead(note = null, volumes = 4, rereads = 3, start = 172_800, end = 259_200)
        sent { last_chapter_read = 14.0 }.filterKeys { it != "chapters" } shouldBe Json.parseToJsonElement(
            """{"note":"","volumes":4,"rereads":3,"score":8,"status":"reading","start_date":172800,"end_date":259200}""",
        ).jsonObject

        // Changed or taken away here
        val dates = sent {
            started_reading_date = case.tracker.day(2)
            finished_reading_date = null
        }
        dates["start_date"].toString() shouldBe "${2 * DAY / 1000}"
        dates["end_date"] shouldBe JsonNull
        // Read once, just before
        requests.map { it.first.method } shouldBe listOf("GET", "PUT")
    }

    @Test
    fun `Hikka isn't written to when the entry there can't be read`() = runBlocking<Unit> {
        val case = cases().first { it.tracker is Hikka }
        listOf(500 to "", 429 to "", 401 to "{}", 200 to "<html>").forEach { failure ->
            withClue(failure) {
                requests.clear()
                answer = { failure }
                shouldThrow<Exception> { case.tracker.update(entry(case.tracker), didReadChapter = true) }
                writes().shouldBeEmpty()
            }
        }
        // Not on the list, it is made there
        requests.clear()
        answer = { if (requests.last().first.method == "GET") 404 to "{}" else hikkaRead(null, 0, 0, null, null) }
        case.tracker.update(
            entry(case.tracker).apply {
                started_reading_date = case.tracker.day(1)
            },
            didReadChapter = true,
        )
        val sent = Json.parseToJsonElement(writes().single().second).jsonObject
        listOf("note", "volumes", "rereads", "start_date").map { sent[it].toString() } shouldBe
            listOf("\"\"", "0", "0", "${DAY / 1000}")
    }

    private fun malStatus(start: String?) = """{"is_rereading":false,"status":"reading","num_chapters_read":12,"score":8
            ${if (start == null) "" else ""","start_date":"$start""""}}"""

    @Test
    fun `chapters read on the wish list count, unless it's the one every entry there has`() = runBlocking<Unit> {
        val case = cases().first { it.tracker is MangaUpdates }
        // The site gives each new entry volume 1 and chapter 1, or 0
        listOf(
            (3 to 40) to (3.0 to 40.0),
            (1 to 1) to (0.0 to 0.0),
            (3 to 1) to (3.0 to 0.0),
        ).forEach { (there, place) ->
            answer = { url ->
                val isRating = url.encodedPath.endsWith("rating")
                val status = """{"volume":${there.first},"chapter":${there.second}}"""
                if (isRating) 404 to "{}" else 200 to """{"list_id":1,"status":$status}"""
            }
            val entry = entry(case.tracker)
            ListEntry.readList(case.tracker, entry) shouldBe true
            (entry.last_volume_read to entry.last_chapter_read) shouldBe place
        }
    }

    @Test
    fun `a pick on MangaUpdates isn't added anew while the list can't be read`() = runBlocking<Unit> {
        val tracker = cases().map { it.tracker }.first { it is MangaUpdates }
        listOf(500 to "", 429 to "", 401 to "{}", 200 to "<html>").forEach { failure ->
            withClue(failure) {
                requests.clear()
                answer = { failure }
                shouldThrow<Exception> { tracker.bind(entry(tracker), hasReadChapters = true) }
                writes().shouldBeEmpty()
            }
        }
    }

    @Test
    fun `what was taken off the list isn't put back by looking`() = runBlocking<Unit> {
        cases().filter { it.tracker !is AnimePlanet }.forEach { case ->
            withClue(case.tracker.name) {
                requests.clear()
                answer = { case.none }
                try {
                    val _ = case.tracker.refresh(entry(case.tracker))
                } catch (_: Exception) {
                }
                writes().shouldBeEmpty()
            }
        }
    }

    @Test
    fun `an entry on the list isn't made private`() = runBlocking<Unit> {
        cases().filter { it.tracker.supportsPrivateTracking }.forEach { case ->
            withClue(case.tracker.name) {
                stored.clear()
                requests.clear()
                answer = { url ->
                    val (code, body) = case.listed(url)
                    code to body.replace(Regex("""private":\s*true"""), """private":false""")
                }
                listEntry.link(case.tracker, entry(case.tracker).apply { private = true }, 1) shouldBe false
                writes().shouldBeEmpty()
                stored.single().private shouldBe false
            }
        }
    }

    @Test
    fun `a private entry is private from the first request on`() = runBlocking<Unit> {
        val able = cases().filter { it.tracker.supportsPrivateTracking }
        able.map { it.tracker.id }.toSet() shouldBe setOf(2L, 3L, 5L, 11L)
        able.forEach { case ->
            withClue(case.tracker.name) {
                requests.clear()
                // Writing fails, or not: only what was sent counts
                answer = { case.none }
                try {
                    val _ = listEntry.link(case.tracker, entry(case.tracker).apply { private = true }, 1)
                } catch (_: Exception) {
                }
                writes().shouldNotBeEmpty()
                writes().forEach { (_, body) -> body.replace(" ", "") shouldContain """private":true""" }
            }
        }
    }

    @Test
    fun `a list that can't be read is left alone`() = runBlocking<Unit> {
        val failures = listOf(500 to "", 429 to "", 401 to "{}", 200 to "<html>")
        val graphQl = failures + (200 to """{"errors":[{"message":"busy"}],"data":null}""")
        cases().forEach { case ->
            val asksByPost = case.tracker is Anilist || case.tracker is Kitsu || case.tracker is Shikimori
            (if (asksByPost) graphQl else failures).forEach { failure ->
                withClue("${case.tracker.name} $failure") {
                    requests.clear()
                    answer = { failure }
                    shouldThrow<Throwable> { listEntry.link(case.tracker, entry(case.tracker), 1) }
                    writes().shouldBeEmpty()
                    stored.shouldBeEmpty()
                }
            }
        }
    }

    @Test
    fun `what isn't on the list is known not to be`() = runBlocking<Unit> {
        cases().forEach { case ->
            withClue(case.tracker.name) {
                requests.clear()
                answer = { case.none }
                case.tracker.listed(entry(case.tracker)) shouldBe null
                writes().shouldBeEmpty()
            }
        }
    }

    @Test
    fun `a new entry gets the progress up to the first chapter left out`() = runBlocking<Unit> {
        val sent = ArrayList<Triple<Double, TrackDate?, Boolean>>()
        val tracker = mockk<Tracker> {
            every { id } returns 2
            every { name } returns "Tracker"
            every { toTrackDate(any()) } answers { TrackDate.Moment(firstArg()) }
            coEvery { listed(any()) } returns null
            coEvery { bind(any(), true) } answers { firstArg() }
            coEvery { update(any(), true) } answers {
                val track = firstArg<eu.kanade.tachiyomi.data.database.models.Track>()
                sent += Triple(track.last_chapter_read, track.started_reading_date, secondArg())
                track
            }
        }
        listEntry.link(tracker, entry(tracker), 1)
        sent shouldBe listOf(Triple(3.0, tracker.day(1), true))
        stored.single().lastReadChapter shouldBe 3.0

        // Linked meanwhile
        listEntry.link(tracker, entry(tracker), 1)
        stored.size shouldBe 1
        sent.size shouldBe 1
    }

    @Test
    fun `a new entry gets no more chapters than it has, and isn't completed by that`() = runBlocking<Unit> {
        val sent = ArrayList<Pair<Double, Boolean>>()
        val tracker = mockk<Tracker> {
            every { id } returns 2
            every { toTrackDate(any()) } answers { TrackDate.Moment(firstArg()) }
            coEvery { listed(any()) } returns null
            coEvery { bind(any(), true) } answers {
                sent += firstArg<eu.kanade.tachiyomi.data.database.models.Track>().last_chapter_read to false
                firstArg()
            }
            coEvery { update(any(), any()) } answers {
                sent += firstArg<eu.kanade.tachiyomi.data.database.models.Track>().last_chapter_read to secondArg()
                firstArg()
            }
        }
        listEntry.link(tracker, entry(tracker).apply { total_chapters = 1 }, 1)
        sent shouldBe listOf(1.0 to false, 1.0 to false)
        stored.single().finishDate shouldBe null
        stored.clear()
        sent.clear()
        listEntry.link(tracker, entry(tracker).apply { total_chapters = 3 }, 1)
        sent shouldBe listOf(3.0 to false, 3.0 to true)
        // The day of the last chapter read, not the one it was linked on
        stored.single().finishDate shouldBe tracker.day(1)
    }

    @Test
    fun `what a tracker refuses is told from what went wrong on the way`() = runBlocking<Unit> {
        val said = mapOf(
            // It trips over its own words
            3L to (500 to """{"error":{"message":"that value `{code: \"ValidationError\"}`"},"data":{}}"""),
            2L to (400 to """{"errors":[{"message":"No \"such\" thing","status":400}],"data":null}"""),
            AnimePlanet.ID to (200 to """{"success":false,"error":"Not finished yet"}"""),
        )
        val words = mapOf(3L to null, 2L to "No \"such\" thing", AnimePlanet.ID to "Not finished yet")
        cases().filter { it.tracker.id in said }.forEach { case ->
            withClue(case.tracker.name) {
                fun answerWrites(with: Pair<Int, String>) {
                    requests.clear()
                    answer = { url ->
                        val body = requests.last().second
                        val path = url.encodedPath
                        val isWrite = "mutation" in body || ("/list/" in path && "/get/" !in path)
                        if (isWrite) with else case.none
                    }
                }
                answerWrites(said.getValue(case.tracker.id))
                shouldThrow<Refused> {
                    listEntry.link(case.tracker, entry(case.tracker), 1)
                }.words shouldBe words[case.tracker.id]
                // Nor is it only shown for a moment when it's asked to change one
                shouldThrow<Refused> {
                    withContext(FailedAnswers.throwing) {
                        case.tracker.setRemoteStatus(entry(case.tracker).apply { library_id = 70 }, case.onHold)
                    }
                }
                answerWrites(500 to "{}")
                val e = shouldThrow<Exception> { listEntry.link(case.tracker, entry(case.tracker), 1) }
                Refusal.of(case.tracker, e) shouldBe null
                stored.shouldBeEmpty()
            }
        }
    }

    @Test
    fun `a login that isn't taken any more is told from an entry that isn't`() = runBlocking<Unit> {
        val case = cases().single { it.tracker is Anilist }
        answer = { 400 to """{"data":null,"errors":[{"message":"Invalid token","status":400}]}""" }
        val byList = shouldThrow<Exception> { listEntry.link(case.tracker, entry(case.tracker), 1) }
        Refusal.of(case.tracker, byList) shouldBe Refusal.LoggedOut
        val bySearch = shouldThrow<Exception> { case.tracker.search("id:1") }
        Refusal.of(case.tracker, bySearch) shouldBe Refusal.LoggedOut
        writes().shouldBeEmpty()
    }

    @Test
    fun `the login's cookies are written out at once`() = runBlocking<Unit> {
        val cookies = mockk<CookieManager>(relaxed = true)
        mockkStatic(CookieManager::class)
        mockkObject(DelayedTrackingUpdateWorker.Companion, AutoTrackingWorker.Companion, ScanWorker.Companion)
        try {
            every { DelayedTrackingUpdateWorker.setupTask(any()) } returns Unit
            every { AutoTrackingWorker.start(any()) } returns Unit
            every { ScanWorker.start(any()) } returns Unit
            every { CookieManager.getInstance() } returns cookies
            answer = { 200 to """<script>"USER_NAME":"me","IS_USER_LOGGED_IN":true;var TOKEN = 'abc1'</script>""" }
            AnimePlanet(dependencies, json, mockk(relaxed = true)).signIn() shouldBe "me"
            verify(exactly = 1) { cookies.flush() }
        } finally {
            unmockkStatic(CookieManager::class)
            unmockkObject(DelayedTrackingUpdateWorker.Companion, AutoTrackingWorker.Companion, ScanWorker.Companion)
        }
    }

    @Test
    fun `another entry takes the place of the one there only when it's a change`() = runBlocking<Unit> {
        val tracker = mockk<Tracker> {
            every { id } returns 2
            coEvery { listed(any()) } answers { TrackSearch.create(2).apply { status = 3 } }
        }
        listEntry.link(tracker, entry(tracker), 1)
        val other = entry(tracker).apply { remote_id = 8 }
        listEntry.link(tracker, other, 1)
        stored.map { it.remoteId } shouldBe listOf(7L)
        listEntry.link(tracker, other, 1, isChange = true)
        stored.last().remoteId shouldBe 8
        listEntry.link(tracker, entry(tracker).apply { remote_id = 7 }, 1, isChange = true)
        stored.size shouldBe 2
    }

    private companion object {
        const val DAY = 86_400_000L

        /** The [number]th day after 1970 began, as the tracker keeps it. */
        fun Tracker.day(number: Int): TrackDate = toTrackDate(Instant.fromEpochMilliseconds(number * DAY))
        const val ON_HOLD_LIST = 4L
    }
}
