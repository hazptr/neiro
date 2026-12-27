package neiro.track

import android.content.Context
import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.tachiyomi.data.track.BaseTracker
import eu.kanade.tachiyomi.data.track.EnhancedTracker
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.data.track.model.TrackSearch
import eu.kanade.tachiyomi.util.system.isOnline
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.runs
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonPrimitive
import neiro.library.HiddenSeries
import neiro.library.SeriesKey
import neiro.series.FakeSharedPreferences
import neiro.series.SeriesSettings
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.history.model.History
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaTracker
import tachiyomi.domain.track.model.Track
import java.io.IOException
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** When a series is asked about, what is found for it, and what comes of the answers. */
class AskTrackingTest {

    private val now = Clock.System.now()

    private var manga = Manga.create().copy(
        id = 1,
        title = "Harbour",
        url = "/1",
        favoriteAt = now - 100.days,
        trackers = mapOf(MangaTracker.AniList to "5", MangaTracker.MyAnimeList to "6"),
    )
    private var lastRead: Instant? = null
    private var chapters = listOf(Chapter.create())
    private var tracked = emptyList<Track>()
    private var isIncognito = false
    private val settings = HashMap<Pair<SeriesKey, String>, String?>()

    private val aniList = tracker(2)
    private val mal = tracker(1)
    private var loggedIn: List<BaseTracker> = listOf(aniList, mal)
    private val catalog = mockk<MangaBakaCatalog>()
    private val store = AndroidPreferenceStore(FakeSharedPreferences())
    private val context = mockk<Context>()
    private val listEntry = mockk<ListEntry>(relaxed = true)

    private fun tracker(trackerId: Long) = mockk<BaseTracker> {
        every { id } returns trackerId
        every { name } returns "$trackerId"
        every { isLoggedIn } returns true
        every { displayScore(any()) } answers { "${firstArg<Track>().score}" }
        coEvery { search(any()) } answers { listOf(entry(trackerId, firstArg())) }
        coEvery { listed(any()) } returns null
    }

    private fun entry(trackerId: Long, name: String) = TrackSearch.create(trackerId).apply {
        title = name
        remote_id = 40 + trackerId
        tracking_url = ""
        authors = listOf("Aoi Mori")
        start_date = "2019-04-01"
        cover_url = "cover"
    }

    private val getManga = mockk<tachiyomi.domain.manga.interactor.GetManga> {
        coEvery { await(any<Long>()) } answers { manga.takeIf { it.id == firstArg<Long>() } }
    }
    private val getChapters = mockk<tachiyomi.domain.chapter.interactor.GetChaptersByMangaId> {
        coEvery { await(any(), any()) } answers { chapters }
    }
    private val seriesSettings = mockk<SeriesSettings> {
        every { get(any(), any()) } answers { settings[firstArg<SeriesKey>() to secondArg()] }
        every { set(any(), any(), any()) } answers { settings[firstArg<SeriesKey>() to secondArg()] = thirdArg() }
    }
    private val finder = TrackFinder(
        tracks = mockk { coEvery { getTracksByMangaId(any()) } answers { tracked } },
        trackerManager = mockk<TrackerManager> {
            every { loggedInTrackers() } answers { loggedIn }
            every { get(any<Long>()) } answers { loggedIn.find { it.id == firstArg<Long>() } }
        },
        seriesSettings = seriesSettings,
        incognito = mockk { coEvery { await(any()) } answers { isIncognito } },
        catalog = catalog,
        preferenceStore = store,
    )
    private val auto = AutoTracking(
        context = context,
        appScope = CoroutineScope(Dispatchers.Unconfined),
        getManga = getManga,
        getChapters = getChapters,
        trackPreferences = TrackPreferences(store),
        seriesSettings = seriesSettings,
        finder = finder,
        listEntry = listEntry,
        preferenceStore = store,
    )
    private val ask = AskTracking(
        context = context,
        getManga = getManga,
        getHistory = mockk {
            coEvery { await(any()) } answers { listOfNotNull(lastRead?.let { History.create().copy(readAt = it) }) }
        },
        getChapters = getChapters,
        seriesSettings = seriesSettings,
        finder = finder,
        auto = auto,
        appScope = CoroutineScope(Dispatchers.Unconfined),
        preferenceStore = store,
    )

    @BeforeEach
    fun setUp() {
        HiddenSeries.publish(emptySet(), emptySet())
        mockkObject(AutoTrackingWorker.Companion)
        every { AutoTrackingWorker.start(any()) } just runs
        mockkStatic("eu.kanade.tachiyomi.util.system.NetworkExtensionsKt")
        every { context.isOnline() } returns true
    }

    @AfterEach
    fun tearDown() {
        HiddenSeries.reset()
        unmockkObject(AutoTrackingWorker.Companion)
        unmockkStatic("eu.kanade.tachiyomi.util.system.NetworkExtensionsKt")
    }

    private fun catalogEntry(aniList: Int, mal: Int) = MangaBakaCatalog.Entry(
        id = 9,
        type = "manga",
        source = mapOf(
            "anilist" to MangaBakaCatalog.SourceId(JsonPrimitive(aniList)),
            "my_anime_list" to MangaBakaCatalog.SourceId(JsonPrimitive(mal)),
        ),
    )

    private fun comesUp(at: Instant = now) = runBlocking { ask.find(1)?.let { ask.comesUp(1, it, at) } ?: false }

    private fun find() = runBlocking { ask.find(1) }

    private fun askedFor(times: Int) = coVerify(exactly = times) { aniList.search(any()) }

    // When it comes up

    @Test
    fun `a series added or read within 30 days is asked about on opening`() {
        comesUp() shouldBe false
        lastRead = now - 31.days
        comesUp() shouldBe false
        lastRead = now - 29.days
        comesUp() shouldBe true
        lastRead = null
        manga = manga.copy(favoriteAt = now - 29.days)
        comesUp() shouldBe true
        comesUp(now + 2.days) shouldBe false
    }

    @Test
    fun `it comes up once, and then no other series does for 7 days`() {
        lastRead = now
        ask.seen(manga, AskedBy.OPENING, now)
        comesUp(now + 8.days) shouldBe false

        manga = manga.copy(id = 1, url = "/2")
        comesUp(now + 6.days) shouldBe false
        comesUp(now + 8.days) shouldBe true
    }

    @Test
    fun `one that came up on adding holds back no other`() {
        lastRead = now
        ask.seen(manga, AskedBy.ADDING, now)
        comesUp() shouldBe false
        manga = manga.copy(url = "/2")
        comesUp() shouldBe true
    }

    @Test
    fun `opened by hand it counts for nothing`() {
        lastRead = now
        ask.seen(manga, AskedBy.HAND, now)
        comesUp() shouldBe true
    }

    @Test
    fun `tracking one lets the next come up, skipping doesn't`() {
        lastRead = now
        val found = find().shouldNotBeNull()
        ask.seen(manga, AskedBy.OPENING, now)
        ask.track(manga, listOf(AutoTracking.Pick(2, "5")), emptySet(), AskedBy.OPENING)
        manga = manga.copy(url = "/2")
        comesUp() shouldBe true

        ask.skip(manga, AskedBy.OPENING, now)
        manga = manga.copy(url = "/3")
        comesUp(now + 6.days) shouldBe false
        comesUp(now + 7.days + 1.minutes) shouldBe true
    }

    @Test
    fun `adding asks, and doesn't track by itself`() = runBlocking<Unit> {
        var added = 0L
        val job = launch(Dispatchers.Unconfined) { added = auto.added.first() }
        auto.onAdded(1)
        yield()
        added shouldBe 1L
        job.cancelAndJoin()
        verify(exactly = 0) { AutoTrackingWorker.start(any()) }
    }

    // When nothing is looked up

    @Test
    fun `automatic and off ask nothing`() {
        find()
        askedFor(1)
        for (start in listOf(StartTracking.AUTOMATIC, StartTracking.OFF)) {
            auto.start.set(start)
            find().shouldBeNull()
            runBlocking { ask.known(1) }.shouldBeNull()
        }
        askedFor(1)
    }

    @Test
    fun `no lookup outside the library, in incognito, for a locked view, or without a connection`() {
        val inLibrary = manga
        manga = manga.copy(favoriteAt = null)
        find().shouldBeNull()
        manga = inLibrary
        isIncognito = true
        find().shouldBeNull()
        isIncognito = false
        HiddenSeries.publish(hidden = emptySet(), locked = setOf(1))
        find().shouldBeNull()
        HiddenSeries.publish(emptySet(), emptySet())
        every { context.isOnline() } returns false
        find().shouldBeNull()
        askedFor(0)
        every { context.isOnline() } returns true
        find().shouldNotBeNull()
    }

    @Test
    fun `no lookup for a series tracked everywhere, nor for trackers that link by themselves`() {
        tracked = listOf(2L, 1L).map { id -> mockk { every { trackerId } returns id } }
        find().shouldBeNull()
        tracked = emptyList()
        loggedIn =
            listOf(mockk<BaseTracker>(moreInterfaces = arrayOf(EnhancedTracker::class)) { every { id } returns 6 })
        find().shouldBeNull()
        loggedIn = emptyList()
        find().shouldBeNull()
        askedFor(0)
    }

    @Test
    fun `one that links by itself doesn't stand for the others`() {
        val enhanced = tracker(6)
        loggedIn = listOf(aniList, enhanced)
        tracked = listOf(mockk { every { trackerId } returns 6 })
        find()!!.trackers.map { it.trackerId } shouldBe listOf(2L)
    }

    // What is found

    @Test
    fun `an entry on the list says how it is there, a new one doesn't`() {
        coEvery { aniList.listed(any()) } returns TrackSearch.create(2).apply {
            status = 3
            last_chapter_read = 8.0
            score = 7.0
        }
        val found = find()!!
        found.title shouldBe "id:5"
        found.people shouldBe listOf("Aoi Mori", "2019")
        found.trackers shouldBe listOf(
            FoundOn(2, FoundOn.State.THERE, "5", Listed(3, 8.0, "7.0")),
            FoundOn(1, FoundOn.State.THERE, "6"),
        )
    }

    @Test
    fun `a tracker that fails or takes too long leaves the others`() {
        coEvery { mal.search(any()) } throws IOException()
        find()!!.trackers.map { it.state } shouldBe listOf(FoundOn.State.THERE, FoundOn.State.NO_ANSWER)

        manga = manga.copy(trackers = manga.trackers + (MangaTracker.AniList to "7"))
        coEvery { mal.search(any()) } coAnswers { awaitCancellation() }
        val began = Clock.System.now()
        find()!!.trackers.map { it.state } shouldBe listOf(FoundOn.State.THERE, FoundOn.State.NO_ANSWER)
        (Clock.System.now() - began < 1.minutes) shouldBe true
    }

    @Test
    fun `without an id from the source nothing is asked, whatever the switch says`() {
        for (named in listOf(emptyMap(), mapOf(MangaTracker.AniList to " "), mapOf(MangaTracker.Hikka to "x"))) {
            manga = manga.copy(trackers = named)
            for (isOn in listOf(false, true)) {
                auto.matchOthers.set(isOn)
                find().shouldBeNull()
                runBlocking { ask.isOffered(1) } shouldBe false
            }
        }
        askedFor(0)
        coVerify(exactly = 0) { mal.search(any()) }
        coVerify(exactly = 0) { catalog.byId(any(), any()) }
    }

    @Test
    fun `other trackers come in with the switch on, and go with it`() {
        manga = manga.copy(trackers = mapOf(MangaTracker.AniList to "5"))
        coEvery { catalog.byId(MangaTracker.AniList, "5") } returns listOf(catalogEntry(5, 6))
        find()!!.trackers shouldBe listOf(FoundOn(2, FoundOn.State.THERE, "5"))
        coVerify(exactly = 0) { catalog.byId(any(), any()) }
        coVerify(exactly = 0) { mal.search(any()) }

        auto.matchOthers.set(true)
        find()!!.trackers shouldBe
            listOf(FoundOn(2, FoundOn.State.THERE, "5"), FoundOn(1, FoundOn.State.THERE, "6"))

        auto.matchOthers.set(false)
        find()!!.trackers.map { it.trackerId } shouldBe listOf(2L)
        coVerify(exactly = 1) { catalog.byId(any(), any()) }
    }

    @Test
    fun `an id that leads nowhere offers nothing, and isn't followed again`() {
        coEvery { aniList.search(any()) } returns emptyList()
        coEvery { mal.search(any()) } returns emptyList()
        repeat(2) { find().shouldBeNull() }
        runBlocking { ask.known(1) }.shouldBeNull()
        askedFor(1)
    }

    @Test
    fun `without any answer it is asked again`() {
        coEvery { aniList.search(any()) } throws IOException()
        coEvery { mal.search(any()) } throws IOException()
        repeat(2) { find().shouldBeNull() }
        askedFor(2)
    }

    @Test
    fun `what was found is known from then on, until the source names another id`() {
        runBlocking { ask.known(1) }.shouldBeNull()
        val found = find()
        find() shouldBe found
        runBlocking { ask.known(1) } shouldBe found
        askedFor(1)
        manga = manga.copy(trackers = manga.trackers + (MangaTracker.AniList to "7"))
        runBlocking { ask.known(1) }.shouldBeNull()
    }

    @Test
    fun `leaving while it looks ends the lookup and keeps nothing`() = runBlocking<Unit> {
        var isAsked = false
        var isEnded = false
        coEvery { mal.search(any()) } coAnswers {
            isAsked = true
            try {
                awaitCancellation()
            } finally {
                isEnded = true
            }
        }
        val looking = launch(Dispatchers.Default) { ask.find(1) }
        while (!isAsked) delay(1)
        looking.cancelAndJoin()
        isEnded shouldBe true
        ask.known(1).shouldBeNull()
        coVerify(exactly = 0) { listEntry.link(any(), any(), any()) }
    }

    // The answers

    @Test
    fun `nothing is written until it is tracked, and a tracker left out stays out`() = runBlocking<Unit> {
        val offer = ask.offer(1, find()!!, AskedBy.ADDING)!!
        offer.toggle(1)
        offer.selected.map { it.trackerId } shouldBe listOf(2L)
        auto.picks(1).first().shouldBeEmpty()
        coVerify(exactly = 0) { aniList.bind(any(), any()) }

        offer.track(ask)
        auto.picks(1).first() shouldBe listOf(AutoTracking.Pick(2, "5"))
        settings[SeriesKey.of(manga) to SeriesSettings.TRACKERS_UNLINKED] shouldBe "[\"1\"]"
        verify(exactly = 1) { AutoTrackingWorker.start(any()) }
    }

    @Test
    fun `skipping is for good, for automatic too`() = runBlocking<Unit> {
        ask.offer(1, find()!!, AskedBy.ADDING)!!.skip(ask)
        ask.known(1).shouldBeNull()
        find().shouldBeNull()
        auto.start.set(StartTracking.AUTOMATIC)
        chapters = listOf(Chapter.create().copy(read = true))
        auto.onRead(1)
        verify(exactly = 0) { AutoTrackingWorker.start(any()) }
    }

    // A tracker logged in to later

    private fun findOn() = find()?.trackers?.map { it.trackerId }

    @Test
    fun `a skipped series is asked about again for a new tracker alone, in spite of the pause`() {
        loggedIn = listOf(aniList)
        lastRead = now
        ask.skip(manga, AskedBy.OPENING, now)
        comesUp() shouldBe false

        loggedIn = listOf(aniList, mal)
        findOn() shouldBe listOf(1L)
        comesUp() shouldBe true
        ask.skip(manga, AskedBy.OPENING, now)
        comesUp(now + 8.days) shouldBe false
        find().shouldBeNull()
    }

    @Test
    fun `one that was left comes up again for a new tracker, once`() {
        loggedIn = listOf(aniList)
        lastRead = now
        ask.seen(manga, AskedBy.OPENING, now)
        comesUp(now + 8.days) shouldBe false

        loggedIn = listOf(aniList, mal)
        comesUp() shouldBe true
        findOn() shouldBe listOf(2L, 1L)
        ask.seen(manga, AskedBy.OPENING, now)
        comesUp(now + 8.days) shouldBe false
    }

    @Test
    fun `a new tracker that doesn't have the series brings nothing up`() {
        loggedIn = listOf(aniList)
        lastRead = now
        ask.seen(manga, AskedBy.ADDING, now)
        coEvery { mal.search(any()) } returns emptyList()
        loggedIn = listOf(aniList, mal)
        comesUp() shouldBe false
    }

    @Test
    fun `a tracked series is asked about for the new tracker, once`() {
        loggedIn = listOf(aniList)
        lastRead = now
        ask.track(manga, listOf(AutoTracking.Pick(2, "5")), emptySet(), AskedBy.OPENING)
        tracked = listOf(mockk { every { trackerId } returns 2 })
        find().shouldBeNull()

        loggedIn = listOf(aniList, mal)
        findOn() shouldBe listOf(1L)
        comesUp() shouldBe true
        ask.seen(manga, AskedBy.OPENING, now)
        find().shouldBeNull()
        runBlocking { ask.isOffered(1) } shouldBe false
    }

    @Test
    fun `an answer goes along when the series is migrated`() = runBlocking<Unit> {
        lastRead = now
        val old = manga
        ask.seen(old, AskedBy.ADDING, now)
        manga = old.copy(url = "/2")
        comesUp() shouldBe true
        auto.onMigrated(old, manga)
        comesUp() shouldBe false
        ask.skip(old, AskedBy.HAND, now)
        auto.onMigrated(old, manga)
        find().shouldBeNull()
    }

    // The way to the search

    private fun isTrackable() = runBlocking { ask.isTrackable(1) }

    @Test
    fun `any series on no tracker can be searched for, also one the source names nowhere`() {
        isTrackable() shouldBe true
        manga = manga.copy(trackers = emptyMap())
        isTrackable() shouldBe true
        askedFor(0)

        tracked = listOf(mockk { every { trackerId } returns 2 })
        isTrackable() shouldBe false
        // One that links by itself doesn't stand for the others
        loggedIn = listOf(aniList, tracker(6))
        tracked = listOf(mockk { every { trackerId } returns 6 })
        isTrackable() shouldBe true
        loggedIn = listOf(tracker(6))
        isTrackable() shouldBe false
    }

    @Test
    fun `there is no way while it's off, in incognito, for a locked view, or outside the library`() {
        auto.start.set(StartTracking.OFF)
        isTrackable() shouldBe false
        auto.start.set(StartTracking.ASK)
        isIncognito = true
        isTrackable() shouldBe false
        isIncognito = false
        HiddenSeries.publish(hidden = emptySet(), locked = setOf(1))
        isTrackable() shouldBe false
        HiddenSeries.publish(emptySet(), emptySet())
        isTrackable() shouldBe true
        val inLibrary = manga
        manga = manga.copy(favoriteAt = null)
        isTrackable() shouldBe false
        manga = inLibrary
        ask.skip(manga, AskedBy.HAND, now)
        isTrackable() shouldBe false
    }

    @Test
    fun `automatic leaves a way only where it has nothing to go by, or failed`() {
        auto.start.set(StartTracking.AUTOMATIC)
        isTrackable() shouldBe false
        auto.failed.set(setOf("1"))
        isTrackable() shouldBe true
        auto.failed.set(emptySet())
        manga = manga.copy(trackers = emptyMap())
        isTrackable() shouldBe true
    }
}
