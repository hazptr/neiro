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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonPrimitive
import mihon.domain.source.interactor.UpdateMangaFromRemote
import neiro.library.HiddenSeries
import neiro.library.SeriesKey
import neiro.series.FakeSharedPreferences
import neiro.series.SeriesSettings
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaTracker
import tachiyomi.domain.track.model.Track
import java.io.IOException
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** When a series is asked about, what is found for it, and what comes of the answers. */
class AskTrackingTest {

    private val now = Clock.System.now()

    private var manga = Manga.create().copy(
        id = 1,
        title = "Harbour",
        url = "/1",
        favoriteAt = now - 100.days,
        initialized = true,
        trackers = mapOf(MangaTracker.AniList to "5", MangaTracker.MyAnimeList to "6"),
    )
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
    private val trackerManager = mockk<TrackerManager> {
        every { loggedInTrackers() } answers { loggedIn }
        every { get(any<Long>()) } answers { loggedIn.find { it.id == firstArg<Long>() } }
        every { loggedInTrackersFlow() } answers { flowOf(loggedIn) }
    }
    private val said = TrackingAnswers(store, trackerManager)
    private val finder = TrackFinder(
        tracks = mockk { coEvery { getTracksByMangaId(any()) } answers { tracked } },
        trackerManager = trackerManager,
        seriesSettings = seriesSettings,
        incognito = mockk { coEvery { await(any()) } answers { isIncognito } },
        catalog = catalog,
        said = said,
        getLibrary = mockk(),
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
        said = said,
        matched = mockk(relaxed = true),
        listEntry = listEntry,
        preferenceStore = store,
    )
    private val updateFromRemote = mockk<UpdateMangaFromRemote> {
        coEvery { this@mockk.invoke(any<Manga>(), any(), any(), any(), any()) } returns Result.failure(IOException())
    }
    private val ask = AskTracking(
        context = context,
        getManga = getManga,
        getChapters = getChapters,
        seriesSettings = seriesSettings,
        finder = finder,
        auto = auto,
        titles = TitleLookup(
            context = context,
            getManga = getManga,
            finder = finder,
            catalog = catalog,
            updateFromRemote = updateFromRemote,
            appScope = CoroutineScope(Dispatchers.Unconfined),
            preferenceStore = store,
        ),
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

    private fun linkedOn(tracker: Long, id: Long = 1) = mockk<Track> {
        every { trackerId } returns tracker
        every { remoteId } returns id
        every { remoteUrl } returns ""
    }

    private fun comesUp() = runBlocking { ask.find(1)?.let { ask.comesUp(1, it) } ?: false }

    private fun find() = runBlocking { ask.find(1) }

    private fun askedFor(times: Int) = coVerify(exactly = times) { aniList.search(any()) }

    // When it comes up

    @Test
    fun `any series in the library is asked about on every opening, however old, until it is skipped`() {
        comesUp() shouldBe true
        ask.seen(manga, AskedBy.OPENING)
        comesUp() shouldBe true
        ask.skip(manga)
        comesUp() shouldBe false

        // Another is asked about right after
        manga = manga.copy(url = "/3")
        comesUp() shouldBe true
    }

    @Test
    fun `one that is on another tracker already is asked about too`() {
        tracked = listOf(linkedOn(2))
        comesUp() shouldBe true
        find()!!.trackers.map { it.trackerId } shouldBe listOf(1L)
        ask.skip(manga)
        comesUp() shouldBe false
    }

    @Test
    fun `one that was just tracked isn't asked about while it is linked, unless that failed`() {
        val found = find()!!
        auto.track(1, listOf(AutoTracking.Pick(2, "5"), AutoTracking.Pick(1, "6")))
        runBlocking { ask.comesUp(1, found) } shouldBe false
        auto.track(1, listOf(AutoTracking.Pick(2, "5", hasFailed = true)))
        runBlocking { ask.comesUp(1, found) } shouldBe true
    }

    @Test
    fun `opened by hand it counts for nothing`() {
        tracked = listOf(linkedOn(2))
        ask.seen(manga, AskedBy.HAND)
        comesUp() shouldBe true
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
    fun `where the library is tracked nothing is asked`() {
        find()
        askedFor(1)
        said.setLibrary(listOf(2, 1), true)
        find().shouldBeNull()
        runBlocking { ask.known(1) }.shouldBeNull()
        said.setLibrary(listOf(1), false)
        find()!!.trackers.map { it.trackerId } shouldBe listOf(1L)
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
        tracked = listOf(2L, 1L).map { linkedOn(it) }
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
        tracked = listOf(linkedOn(6))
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
        ask.longPatience = 100.milliseconds
        val began = Clock.System.now()
        find()!!.trackers.map { it.state } shouldBe listOf(FoundOn.State.THERE, FoundOn.State.NO_ANSWER)
        (Clock.System.now() - began < 1.minutes) shouldBe true
    }

    @Test
    fun `without an id from the source nothing is asked, whatever the switch says`() {
        for (named in listOf(emptyMap(), mapOf(MangaTracker.AniList to " "), mapOf(MangaTracker.Hikka to "x"))) {
            manga = manga.copy(trackers = named)
            for (isOn in listOf(false, true)) {
                said.setMangaBaka(isOn)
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

        said.setMangaBaka(true)
        find()!!.trackers shouldBe
            listOf(FoundOn(2, FoundOn.State.THERE, "5"), FoundOn(1, FoundOn.State.THERE, "6", isMatched = true))

        said.setMangaBaka(false)
        find()!!.trackers.map { it.trackerId } shouldBe listOf(2L)
        coVerify(exactly = 1) { catalog.byId(any(), any()) }
    }

    @Test
    fun `one entry linked by hand gives the others with the switch on, also one the source names nowhere`() {
        manga = manga.copy(trackers = emptyMap())
        tracked = listOf(linkedOn(2, 5))
        coEvery { catalog.byId(MangaTracker.AniList, "5") } returns listOf(catalogEntry(5, 6))
        find().shouldBeNull()

        said.setMangaBaka(true)
        comesUp() shouldBe true
        find()!!.trackers shouldBe listOf(FoundOn(1, FoundOn.State.THERE, "6", isMatched = true))
        ask.seen(manga, AskedBy.OPENING)
        comesUp() shouldBe false
    }

    @Test
    fun `the others wait their turn at a busy catalog when an entry is selected`() = runBlocking<Unit> {
        said.setMangaBaka(true)
        coEvery { catalog.byId(MangaTracker.AniList, "5") } coAnswers {
            delay(5.seconds)
            listOf(catalogEntry(5, 6))
        }
        ask.matching(MangaTracker.AniList, "5", listOf(mal)) shouldBe
            listOf(FoundOn(1, FoundOn.State.THERE, "6", isMatched = true))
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
    fun `leaving while it looks doesn't end the lookup, and coming back joins it`() = runBlocking<Unit> {
        val isAsked = CompletableDeferred<Unit>()
        val answers = CompletableDeferred<Unit>()
        coEvery { mal.search(any()) } coAnswers {
            isAsked.complete(Unit)
            answers.await()
            listOf(entry(1, "Harbour"))
        }
        val looking = launch(Dispatchers.Default) { ask.find(1) }
        isAsked.await()
        looking.cancelAndJoin()
        val again = async(Dispatchers.Default) { ask.find(1) }
        delay(50)
        answers.complete(Unit)
        val found = again.await().shouldNotBeNull()
        ask.known(1) shouldBe found
        coVerify(exactly = 1) { mal.search(any()) }
        coVerify(exactly = 0) { listEntry.link(any(), any(), any()) }
    }

    private fun sourceAskedFor(times: Int) =
        coVerify(exactly = times) { updateFromRemote.invoke(any<Manga>(), any(), any(), any(), any()) }

    @Test
    fun `a source that named no ids is asked for them once`() {
        val ids = manga.trackers
        manga = manga.copy(trackers = emptyMap())
        find().shouldBeNull()
        // It didn't answer
        coEvery { updateFromRemote.invoke(any<Manga>(), any(), any(), any(), any()) } coAnswers {
            manga = manga.copy(trackers = ids)
            Result.success(mockk())
        }
        comesUp() shouldBe true
        sourceAskedFor(2)

        manga = manga.copy(trackers = emptyMap())
        find().shouldBeNull()
        sourceAskedFor(2)
    }

    @Test
    fun `the source isn't asked where nothing would be looked up, nor while the page fetches the details`() {
        val inLibrary = manga.copy(trackers = emptyMap())
        for (other in listOf(inLibrary.copy(favoriteAt = null), inLibrary.copy(initialized = false))) {
            manga = other
            find()
        }
        manga = inLibrary
        isIncognito = true
        find()
        isIncognito = false
        ask.skip(manga)
        find()
        sourceAskedFor(0)
    }

    @Test
    fun `without the catalog the ids of the source are enough, and it is asked again`() {
        manga = manga.copy(trackers = mapOf(MangaTracker.AniList to "5"))
        said.setMangaBaka(true)
        coEvery { catalog.byId(any(), any()) } throws IOException()
        repeat(2) { find()!!.trackers.filter { it.isThere }.map { it.trackerId } shouldBe listOf(2L) }
        coVerify(exactly = 2) { catalog.byId(any(), any()) }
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
        said.setLibrary(listOf(2, 1), true)
        chapters = listOf(Chapter.create().copy(read = true))
        auto.onRead(1)
        verify(exactly = 0) { AutoTrackingWorker.start(any()) }
    }

    // A tracker logged in to later

    private fun findOn() = find()?.trackers?.map { it.trackerId }

    @Test
    fun `a skipped series is asked about again for a new tracker alone`() {
        loggedIn = listOf(aniList)
        ask.skip(manga)
        comesUp() shouldBe false

        loggedIn = listOf(aniList, mal)
        findOn() shouldBe listOf(1L)
        comesUp() shouldBe true
        ask.skip(manga)
        comesUp() shouldBe false
        find().shouldBeNull()
    }

    @Test
    fun `a new tracker that doesn't have the series brings nothing up`() {
        loggedIn = listOf(aniList)
        ask.skip(manga)
        coEvery { mal.search(any()) } returns emptyList()
        loggedIn = listOf(aniList, mal)
        comesUp() shouldBe false
    }

    @Test
    fun `a tracked series is asked about for the new tracker, once`() {
        loggedIn = listOf(aniList)
        ask.track(manga, listOf(AutoTracking.Pick(2, "5")), emptySet())
        tracked = listOf(linkedOn(2))
        find().shouldBeNull()

        loggedIn = listOf(aniList, mal)
        findOn() shouldBe listOf(1L)
        comesUp() shouldBe true
        ask.seen(manga, AskedBy.OPENING)
        find().shouldBeNull()
        runBlocking { ask.isOffered(1) } shouldBe false
    }

    @Test
    fun `an answer goes along when the series is migrated`() = runBlocking<Unit> {
        val old = manga
        tracked = listOf(linkedOn(2))
        ask.seen(old, AskedBy.ADDING)
        manga = old.copy(url = "/2")
        comesUp() shouldBe true
        auto.onMigrated(old, manga)
        comesUp() shouldBe false
        tracked = emptyList()
        comesUp() shouldBe true
        ask.skip(old)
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

        tracked = listOf(linkedOn(2))
        isTrackable() shouldBe false
        // One that links by itself doesn't stand for the others
        loggedIn = listOf(aniList, tracker(6))
        tracked = listOf(linkedOn(6))
        isTrackable() shouldBe true
        loggedIn = listOf(tracker(6))
        isTrackable() shouldBe false
    }

    @Test
    fun `there is no way in incognito, for a locked view, or outside the library`() {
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
        ask.skip(manga)
        isTrackable() shouldBe false
    }

    @Test
    fun `automatic leaves a way only where it has nothing to go by, or failed`() {
        said.setLibrary(listOf(2, 1), true)
        isTrackable() shouldBe false
        auto.failed.set(setOf("1"))
        isTrackable() shouldBe true
        auto.failed.set(emptySet())
        manga = manga.copy(trackers = emptyMap())
        isTrackable() shouldBe true
    }
}
