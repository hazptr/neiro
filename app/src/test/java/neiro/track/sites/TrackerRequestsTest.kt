package neiro.track.sites

import android.net.Uri
import eu.kanade.domain.track.interactor.AddTracks
import eu.kanade.domain.track.interactor.RefreshTracks
import eu.kanade.domain.track.interactor.SyncChapterProgressWithTrack
import eu.kanade.domain.track.interactor.TrackChapter
import eu.kanade.domain.track.model.toDbTrack
import eu.kanade.domain.track.model.toDomainTrack
import eu.kanade.domain.track.service.DelayedTrackingUpdateWorker
import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.domain.track.store.DelayedTrackingStore
import eu.kanade.tachiyomi.KIRITIMATI
import eu.kanade.tachiyomi.data.track.BaseTracker
import eu.kanade.tachiyomi.data.track.DeletableTracker
import eu.kanade.tachiyomi.data.track.TrackerDependencies
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.data.track.mockUri
import eu.kanade.tachiyomi.data.track.model.TrackSearch
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.runs
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import mihon.core.common.MangaOrdinal
import neiro.db.TestDatabase
import neiro.network.FailedAnswers
import neiro.series.FakeSharedPreferences
import neiro.track.ListEntry
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.util.DefaultTimeZone
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.data.track.TrackRepositoryImpl
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.chapter.interactor.UpdateChapter
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.model.ReadingProgress
import tachiyomi.domain.history.interactor.GetHistory
import tachiyomi.domain.history.model.History
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.track.interactor.GetTracks
import tachiyomi.domain.track.interactor.UpsertTrack
import tachiyomi.domain.track.model.Track
import tachiyomi.domain.track.model.TrackDate
import java.io.File
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * What each tracker's site is sent, and what the app stores, for a chapter read, a new link, a refresh and each of the
 * dialogs. It is all in `resources/neiro/tracker-requests`, one file for a site. A change there is a change to people's
 * lists: when one is meant, copy the new file from `build/neiro/tracker-requests` and read the difference.
 */
@DefaultTimeZone(KIRITIMATI)
class TrackerRequestsTest {
    private val database = TestDatabase()
    private val tracks = TrackRepositoryImpl(database.database)
    private val told = StringBuilder()
    private lateinit var site: SiteStandIn
    private lateinit var tracker: BaseTracker
    private lateinit var waiting: DelayedTrackingStore
    private lateinit var addTracks: AddTracks

    /** The chapters here, each with whether it is read. */
    private var chapters = emptyMap<Double, Boolean>()
    private val getChapters = mockk<GetChaptersByMangaId> {
        coEvery { await(any(), any()) } answers {
            chapters.map { (number, isRead) ->
                Chapter.create().copy(number = MangaOrdinal.parse("$number"), read = isRead)
            }
        }
    }
    private val getHistory = mockk<GetHistory> {
        coEvery { await(1) } answers {
            if (chapters.containsValue(true)) listOf(FIRST, LAST).map(::read) else emptyList()
        }
    }

    private fun read(at: Instant) = mockk<History> { every { readAt } returns at }

    @BeforeEach
    fun setUp() {
        mockUri()
        mockkObject(Clock.System, DelayedTrackingUpdateWorker.Companion)
        every { Clock.System.now() } returns NOW
        every { DelayedTrackingUpdateWorker.setupTask(any()) } just runs
        runBlocking { database.manga(1) }
    }

    @AfterEach
    fun tearDown() {
        database.close()
        unmockkObject(Clock.System)
        unmockkStatic(Uri::class)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "AniList", "MyAnimeList", "Kitsu", "Shikimori", "Bangumi", "MangaUpdates", "Hikka", "MangaBaka", "Comick",
            "Anime-Planet", "Komga", "Kavita", "Suwayomi",
        ],
    )
    fun `sends what it always sent, and stores the same`(name: String) = runBlocking<Unit> {
        site = SITES.getValue(name)()
        newTracker()
        chaptersRead()
        linksMade()
        refreshes()
        dialogs()
        told.appendLine("# What the requests ask")
        site.documents.forEach { (_, document) -> told.appendLine(document) }

        val file = "neiro/tracker-requests/$name.txt"
        File("build/$file").apply { parentFile.mkdirs() }.writeText("$told")
        "$told" shouldBe javaClass.classLoader.getResource(file)?.readText()
    }

    private suspend fun chaptersRead() {
        told.appendLine("# A chapter is read")
        val reading = tracker.getReadingStatus()
        reads("the next one", Standing(reading, 5.0), 6.0)
        reads("the next one, of volume 2", Standing(reading, 5.0), 6.0, volume = 2.0)
        reads("the first one", Standing(site.planned ?: 1, 0.0), 1.0)
        reads("half a chapter on", Standing(reading, 5.0), 5.5)
        reads("half a chapter back", Standing(reading, 5.0), 4.5)
        reads("the last one", Standing(reading, 9.0), 10.0)
        reads("the last one, started and with a score", Standing(reading, 9.0, score = score(), start = DAY), 10.0)
        reads("past the last one", Standing(reading, 9.0), 12.0)
        reads("of a completed series", Standing(tracker.getCompletionStatus(), 10.0, start = DAY, end = DAY), 11.0)
        reads("the list is further than the app thinks", Standing(reading, 8.0), 5.0, stored = 2.0)
        reads("the list is behind what the app thinks", Standing(reading, 3.0), 5.0, stored = 8.0)
        site.planned?.let { reads("of one planned, with chapters read", Standing(it, 4.0, volumes = 2), 5.0) }
        site.onHold?.let { reads("of one on hold", Standing(it, 3.0), 4.0) }
        if (site.source == null) {
            reads("the last one known, without a total", Standing(reading, 9.0, total = null), 10.0)
            reads("the next one of a private entry", Standing(reading, 5.0, isPrivate = true), 6.0)
            reads("no longer on the list", null, 6.0)
        }
        rereading()?.let {
            reads("again", Standing(it, 3.0, end = DAY), 4.0)
            reads("again, the first one", Standing(it, 0.0, end = DAY), 1.0)
            reads("again, the last one", Standing(it, 9.0, end = DAY), 10.0)
        }
    }

    private suspend fun linksMade() {
        told.appendLine("# A series is linked")
        val reading = tracker.getReadingStatus()
        if (site.source != null) {
            links("none read, none there", Standing(1, 0.0), upTo(0))
            links("5 read, none there", Standing(1, 0.0), upTo(5))
            links("none read, 5 there", Standing(reading, 5.0), upTo(0))
            links("5 and a half read, 5 there", Standing(reading, 5.0), upTo(5, 5.5))
            links("all read, 5 there", Standing(reading, 5.0), upTo(10))
            return
        }
        links("not on the list, none read", null, upTo(0))
        links("not on the list, 5 read", null, upTo(5))
        links("not on the list, 5 and a half read", null, upTo(5, 5.5))
        links("not on the list, 5 read and the 8th", null, upTo(5, 8.0))
        links("not on the list, all read", null, upTo(10))
        links("not on the list, all read, without a total", null, upTo(10), total = 0)
        links("not on the list, read past the last", null, upTo(12))
        links("on the list, none read", Standing(reading, 5.0), upTo(0))
        links("on the list, further here", Standing(reading, 5.0, start = DAY), upTo(7))
        links("on the list, half a chapter further here", Standing(reading, 5.0), upTo(5, 5.5))
        links("on the list, further there", Standing(reading, 7.0), upTo(5))
        links("on the list, all read here", Standing(reading, 9.0), upTo(10))
        links("planned, further here", Standing(site.planned!!, 0.0), upTo(5))
        links("on hold, further here", Standing(site.onHold!!, 3.0), upTo(5))
        links("completed, further here", Standing(tracker.getCompletionStatus(), 10.0, end = DAY), upTo(12))
        rereading()?.let { links("rereading, further here", Standing(it, 3.0, end = DAY), upTo(5)) }

        told.appendLine("# Neiro links a series")
        linksQuietly("not on the list, none read", null, upTo(0))
        linksQuietly("not on the list, 5 read", null, upTo(5))
        linksQuietly("not on the list, all read", null, upTo(10))
        linksQuietly("not on the list, read past the last", null, upTo(12))
        linksQuietly("on the list, further here", Standing(reading, 5.0), upTo(7))
        linksQuietly("on hold, further here", Standing(site.onHold!!, 3.0, score = score(), start = DAY), upTo(5))
    }

    private suspend fun refreshes() {
        told.appendLine("# A refresh")
        val reading = tracker.getReadingStatus()
        val end = Standing(tracker.getCompletionStatus(), 10.0, score = score(), start = DAY, end = DAY)
        refreshes("further there", Standing(reading, 7.0, isPrivate = true), stored = 5.0)
        refreshes("further here", Standing(reading, 3.0), stored = 5.0)
        refreshes("completed there", end, stored = 5.0)
        site.onHold?.let { refreshes("on hold there", Standing(it, 5.0), stored = 5.0) }
        rereading()?.let { refreshes("rereading there", Standing(it, 2.0, end = DAY), stored = 10.0) }
        if (site.source == null) {
            refreshes("without a total", Standing(reading, 5.0, total = null), stored = 5.0)
            refreshes("no longer on the list", null, stored = 5.0)
        } else {
            refreshes("further here, and read", Standing(reading, 3.0), stored = 3.0, here = upTo(5))
        }
    }

    private suspend fun dialogs() {
        told.appendLine("# A dialog")
        val reading = Standing(tracker.getReadingStatus(), 5.0, score = score(), start = DAY)
        val started = TrackDate.Day(LocalDate(2026, 11, 2))
        tracker.getStatusList().forEach { status ->
            changes("status $status", reading) { tracker.setRemoteStatus(it, status) }
        }
        changes("completed on a day", reading.copy(end = DAY)) {
            tracker.setRemoteStatus(it, tracker.getCompletionStatus())
        }
        listOf(0, 6, 10, 12).forEach { chapter ->
            changes("chapter $chapter", reading) { tracker.setRemoteLastChapterRead(it, chapter) }
        }
        changes("chapter 1 of one not started", Standing(site.planned ?: 1, 0.0)) {
            tracker.setRemoteLastChapterRead(it, 1)
        }
        site.onHold?.let { onHold ->
            changes("chapter 6 of one on hold", reading.copy(status = onHold)) {
                tracker.setRemoteLastChapterRead(it, 6)
            }
        }
        rereading()?.let { rereading ->
            changes("chapter 1 of one read again", Standing(rereading, 0.0)) { tracker.setRemoteLastChapterRead(it, 1) }
        }
        if (site.source == null) {
            val unknown = reading.copy(total = null)
            changes("completed, without a total", unknown) {
                tracker.setRemoteStatus(it, tracker.getCompletionStatus())
            }
            changes("chapter 10, without a total", unknown) { tracker.setRemoteLastChapterRead(it, 10) }
        }
        site.score?.let { (_, words) ->
            changes("score $words", reading.copy(score = 0.0)) { tracker.setRemoteScore(it, words) }
            changes("no score", reading) { tracker.setRemoteScore(it, tracker.getScoreList().first()) }
        }
        if (tracker.supportsReadingDates) {
            changes("another start", reading) { tracker.setRemoteStartDate(it, started) }
            changes("no start", reading) { tracker.setRemoteStartDate(it, null) }
            changes("an end", reading) { tracker.setRemoteFinishDate(it, started) }
            changes("no end", reading.copy(end = DAY)) { tracker.setRemoteFinishDate(it, null) }
        }
        if (tracker.supportsPrivateTracking) {
            changes("private", reading) { tracker.setRemotePrivate(it, true) }
            changes("no longer private", reading.copy(isPrivate = true)) { tracker.setRemotePrivate(it, false) }
        }
        (tracker as? DeletableTracker)?.let { deletable ->
            case("taken off the list", reading, stored = 5.0) { deletable.delete(link()) }
        }
    }

    private suspend fun reads(
        what: String,
        there: Standing?,
        chapter: Double,
        stored: Double? = there?.chapters,
        volume: Double? = null,
    ) = case(what, there, stored ?: 5.0) {
        TrackChapter(GetTracks(tracks), manager(), UpsertTrack(tracks), waiting)
            .await(mockk(), 1, ReadingProgress(volume, chapter))
    }

    private suspend fun links(
        what: String,
        there: Standing?,
        here: Map<Double, Boolean>,
        total: Long = Standing.TOTAL.toLong(),
    ) = case(what, there, stored = null, here) {
        val source = site.source
        if (source == null) {
            addTracks.bind(tracker, found(total).apply { manga_id = 1 }, 1)
        } else {
            val manga = Manga.create().copy(id = 1, source = source.id, url = site.seriesUrl)
            addTracks.bindEnhancedTrackers(manga, source)
        }
    }

    private suspend fun linksQuietly(what: String, there: Standing?, here: Map<Double, Boolean>) =
        case(what, there, stored = null, here) {
            val isNew = ListEntry(tracks, getChapters, getHistory).link(tracker, found(Standing.TOTAL.toLong()), 1)
            told.appendLine("  new on the list: $isNew")
        }

    private suspend fun refreshes(
        what: String,
        there: Standing?,
        stored: Double,
        here: Map<Double, Boolean> = emptyMap(),
    ) = case(what, there, stored, here) {
        RefreshTracks(GetTracks(tracks), manager(), UpsertTrack(tracks), sync()).await(1)
            .forEach { (_, error) -> throw error }
    }

    private suspend fun changes(what: String, there: Standing, change: suspend (DbTrack) -> Unit) =
        case(what, there, there.chapters) { change(link().toDbTrack()) }

    /**
     * Runs [action] on a new start of the app. The series stands [there] on the list, and the app has the link with
     * [stored] chapters read, or none for null.
     */
    private suspend fun case(
        what: String,
        there: Standing?,
        stored: Double?,
        here: Map<Double, Boolean> = emptyMap(),
        action: suspend () -> Unit,
    ) {
        newTracker()
        site.standing = there
        chapters = here
        tracks.delete(1, tracker.id)
        if (stored != null) tracks.upsert(linkOf(there ?: Standing(tracker.getReadingStatus()), stored))
        site.asked.clear()
        told.appendLine("- $what")
        try {
            withContext(FailedAnswers.throwing) { action() }
        } catch (e: Exception) {
            told.appendLine("  failed: ${e.message.orEmpty().ifEmpty { e::class.simpleName }}")
        }
        site.asked.forEach { told.appendLine("  $it") }
        told.appendLine("  stored: ${row()}")
        waiting.getItems().forEach { told.appendLine("  waits: ${it.lastChapterRead} of ${it.lastReadDate}") }
    }

    private fun newTracker() {
        val file = FakeSharedPreferences()
        waiting = DelayedTrackingStore(mockk { every { getSharedPreferences(any(), any()) } returns file })
        addTracks = AddTracks(UpsertTrack(tracks), sync(), getChapters, mockk(), getHistory)
        tracker = site.tracker(
            TrackerDependencies(
                context = mockk(relaxed = true),
                trackPreferences = TrackPreferences(AndroidPreferenceStore(FakeSharedPreferences())),
                networkHelper = lazyOf(mockk { every { client } returns site.client }),
                addTracks = lazyOf(addTracks),
                upsertTrack = lazyOf(UpsertTrack(tracks)),
            ),
        )
        addTracks = AddTracks(UpsertTrack(tracks), sync(), getChapters, manager(), getHistory)
    }

    private fun manager() = mockk<TrackerManager> {
        every { get(tracker.id) } returns tracker
        every { loggedInTrackers() } returns listOf(tracker)
    }

    private fun sync() = SyncChapterProgressWithTrack(
        mockk<UpdateChapter> {
            coEvery { awaitAll(any()) } answers {
                told.appendLine("  marks read here: ${firstArg<List<*>>().size}")
            }
        },
        UpsertTrack(tracks),
        getChapters,
    )

    private suspend fun link(): Track = tracks.getTracksByMangaId(1).single()

    private fun linkOf(at: Standing, chapters: Double): Track = found(at.total?.toLong() ?: 0).apply {
        manga_id = 1
        library_id = 5
        status = at.status
        score = at.score
        last_volume_read = at.volumes.toDouble()
        last_chapter_read = chapters
        total_volumes = if (tracker.supportsVolumes) Standing.VOLUMES.toLong() else 0
        started_reading_date = at.start?.let(::date)
        finished_reading_date = at.end?.let(::date)
        private = at.isPrivate
    }.toDomainTrack(idRequired = false)!!

    private fun date(day: String) = if (tracker.keepsTimeOfReadingDates) {
        TrackDate.Moment(Instant.parse("${day}T08:00:00Z"))
    } else {
        TrackDate.parse(day)
    }

    /** The series as the tracker's search gives it. */
    private fun found(total: Long) = TrackSearch.create(tracker.id).apply {
        remote_id = SiteStandIn.ID
        title = SiteStandIn.TITLE
        total_chapters = total
        tracking_url = site.seriesUrl
    }

    /** The link as the table has it. Its id there, address and title only when they aren't the series' own, volumes only when it has some. */
    private suspend fun row(): String {
        val row = database.rows("SELECT ${COLUMNS.keys.joinToString()} FROM manga_track", COLUMNS.size).singleOrNull()
            ?: return "nothing"
        val own = listOf("${SiteStandIn.ID}", site.seriesUrl, SiteStandIn.TITLE)
        return COLUMNS.values.zip(row)
            .filterNot { (column, value) -> value in own || ("volume" in column && value?.toDouble() == 0.0) }
            .joinToString { (column, value) -> "$column $value" }
    }

    private fun score() = site.score?.first ?: 0.0

    private fun rereading() = tracker.getRereadingStatus().takeIf { it >= 0 }

    /** Chapters 1 to 12, read up to [last], and [more] that are read. */
    private fun upTo(last: Int, vararg more: Double) =
        (1..12).associate { it.toDouble() to (it <= last) } + more.associateWith { true }

    private companion object {
        /** In the time zone of the tests it is the day after already. */
        val NOW = Instant.parse("2026-12-20T20:43:07Z")
        val FIRST = Instant.parse("2026-12-01T09:00:00Z")
        val LAST = Instant.parse("2026-12-10T09:00:00Z")
        const val DAY = "2026-11-01"

        /** The columns of a link, and what they are called here. */
        val COLUMNS = mapOf(
            "last_read_chapter" to "chapter",
            "total_chapters" to "of",
            "last_read_volume" to "volume",
            "total_volumes" to "of volumes",
            "status" to "status",
            "score" to "score",
            "start_date" to "from",
            "finish_date" to "to",
            "private" to "private",
            "library_id" to "entry",
            "remote_id" to "id",
            "remote_url" to "at",
            "title" to "title",
        )
        val SITES = listOf(
            ::AniListStandIn,
            ::MyAnimeListStandIn,
            ::KitsuStandIn,
            ::ShikimoriStandIn,
            ::BangumiStandIn,
            ::MangaUpdatesStandIn,
            ::HikkaStandIn,
            ::MangaBakaStandIn,
            ::ComickStandIn,
            ::AnimePlanetStandIn,
            ::KomgaStandIn,
            ::KavitaStandIn,
            ::SuwayomiStandIn,
        ).associateBy { it().name }
    }
}

private typealias DbTrack = eu.kanade.tachiyomi.data.database.models.Track
