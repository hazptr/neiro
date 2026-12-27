package neiro.track

import eu.kanade.domain.track.model.AutoTrackState
import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.tachiyomi.data.track.BaseTracker
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.data.track.model.TrackSearch
import eu.kanade.tachiyomi.network.HttpException
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.runs
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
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
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaTracker
import tachiyomi.domain.track.model.Track
import java.io.IOException
import kotlin.time.Instant

class AutoTrackingTest {

    private var manga = Manga.create().copy(
        id = 1,
        title = "Harbour",
        author = "Aoi Mori",
        url = "/1",
        favoriteAt = Instant.fromEpochSeconds(1),
    )
    private var isRead = true
    private var tracked = emptyList<Track>()
    private val settings = HashMap<SeriesKey, String?>()
    private val linked = ArrayList<Pair<Long, String>>()

    private val aniList = tracker(2)
    private val mal = tracker(1)
    private var loggedIn = listOf(aniList, mal)
    private val catalog = mockk<MangaBakaCatalog>()
    private val store = AndroidPreferenceStore(FakeSharedPreferences())
    private val trackPreferences = TrackPreferences(store)

    private fun tracker(trackerId: Long) = mockk<BaseTracker> {
        every { id } returns trackerId
        every { name } returns "$trackerId"
        coEvery { search(any()) } answers { listOf(TrackSearch().apply { title = firstArg() }) }
    }

    private val auto = AutoTracking(
        context = mockk(),
        appScope = CoroutineScope(Dispatchers.Unconfined),
        getManga = mockk { coEvery { await(any<Long>()) } answers { manga.takeIf { it.id == firstArg<Long>() } } },
        getChapters = mockk {
            coEvery { await(any(), any()) } answers { listOf(Chapter.create().copy(read = isRead)) }
        },
        tracks = mockk { coEvery { getTracksByMangaId(any()) } answers { tracked } },
        trackerManager = mockk<TrackerManager> { every { loggedInTrackers() } answers { loggedIn } },
        trackPreferences = trackPreferences,
        seriesSettings = mockk {
            every { get(any(), SeriesSettings.TRACKERS_UNLINKED) } answers { settings[firstArg()] }
            every { set(any(), SeriesSettings.TRACKERS_UNLINKED, any()) } answers { settings[firstArg()] = thirdArg() }
        },
        catalog = catalog,
        listEntry = mockk {
            coEvery { link(any(), any(), any()) } answers {
                linked += firstArg<Tracker>().id to secondArg<TrackSearch>().title
            }
        },
        preferenceStore = store,
    ).apply { isOn.set(true) }

    @BeforeEach
    fun setUp() {
        HiddenSeries.publish(emptySet(), emptySet())
        mockkObject(AutoTrackingWorker.Companion)
        every { AutoTrackingWorker.start(any()) } just runs
        coEvery { catalog.byId(any(), any()) } returns emptyList()
        coEvery { catalog.byTitle(any()) } returns emptyList()
    }

    @AfterEach
    fun tearDown() {
        HiddenSeries.reset()
        unmockkObject(AutoTrackingWorker.Companion)
    }

    private fun entry(aniList: Int, mal: Int?) = MangaBakaCatalog.Entry(
        id = 9,
        type = "manga",
        titles = listOf(MangaBakaCatalog.Title("harbour")),
        authors = listOf("MORI Aoi"),
        source = mapOf(
            "anilist" to MangaBakaCatalog.SourceId(JsonPrimitive(aniList)),
            "my_anime_list" to mal?.let { MangaBakaCatalog.SourceId(JsonPrimitive(it)) },
        ),
    )

    private fun starts(count: Int) = verify(exactly = count) { AutoTrackingWorker.start(any()) }

    @Test
    fun `a series of a locked view stays off the lists, unlocked or not`() = runBlocking<Unit> {
        HiddenSeries.publish(hidden = emptySet(), locked = setOf(1))
        auto.onRead(1)
        starts(0)
    }

    @Test
    fun `only a series in the library with a read chapter gets in line`() = runBlocking<Unit> {
        manga = manga.copy(favoriteAt = null)
        auto.onRead(1)
        manga = manga.copy(favoriteAt = Instant.fromEpochSeconds(1))
        isRead = false
        auto.onAdded(1)
        starts(0)
        isRead = true
        auto.onAdded(1)
        starts(1)
        auto.onRead(1)
        starts(2)
    }

    @Test
    fun `nothing happens while it's off, or no tracker is missing`() = runBlocking<Unit> {
        auto.isOn.set(false)
        auto.onRead(1)
        auto.isOn.set(true)
        loggedIn = emptyList()
        auto.onRead(1)
        // One that links by itself
        loggedIn = listOf(tracker(6))
        auto.onRead(1)
        starts(0)
    }

    @Test
    fun `reads the trackers aren't told of don't link either`() = runBlocking<Unit> {
        trackPreferences.autoUpdateTrack.set(false)
        auto.onRead(1)
        trackPreferences.autoUpdateTrackOnMarkRead.set(AutoTrackState.ASK)
        auto.onMarkedRead(setOf(1))
        starts(0)
        trackPreferences.autoUpdateTrackOnMarkRead.set(AutoTrackState.ALWAYS)
        auto.onMarkedRead(setOf(1))
        starts(1)
    }

    @Test
    fun `the source's ids are enough`() = runBlocking<Unit> {
        manga = manga.copy(trackers = mapOf(MangaTracker.AniList to " 5 ", MangaTracker.MyAnimeList to "6"))
        auto.onRead(1)
        auto.run() shouldBe true
        linked shouldBe listOf(2L to "id:5", 1L to "id:6")
        coVerify(exactly = 0) { catalog.byId(any(), any()) }
    }

    @Test
    fun `an id the source names, or the user linked, gives the others`() = runBlocking<Unit> {
        coEvery { catalog.byId(MangaTracker.AniList, "5") } returns listOf(entry(aniList = 5, mal = 6))
        manga = manga.copy(trackers = mapOf(MangaTracker.AniList to "5"))
        auto.onRead(1)
        auto.run() shouldBe true
        linked shouldBe listOf(2L to "id:5", 1L to "id:6")

        linked.clear()
        manga = manga.copy(trackers = emptyMap())
        tracked = listOf(
            mockk {
                every { trackerId } returns 2
                every { remoteId } returns 5
            },
        )
        auto.onRead(1)
        auto.run() shouldBe true
        linked shouldBe listOf(1L to "id:6")
        coVerify(exactly = 0) { catalog.byTitle(any()) }
    }

    @Test
    fun `the title gives what no id does, and a series it doesn't settle is asked for once`() = runBlocking<Unit> {
        coEvery { catalog.byTitle("Harbour") } returns listOf(entry(aniList = 5, mal = null))
        auto.onRead(1)
        auto.run() shouldBe true
        linked shouldBe listOf(2L to "id:5")

        coEvery { catalog.byTitle("Other") } returns listOf(entry(aniList = 5, mal = 6))
        manga = manga.copy(title = "Other")
        repeat(3) {
            auto.onRead(1)
            auto.run() shouldBe true
        }
        linked.size shouldBe 1
        coVerify(exactly = 1) { catalog.byTitle("Other") }
    }

    @Test
    fun `without an author the title isn't asked for`() = runBlocking<Unit> {
        manga = manga.copy(author = null)
        auto.onRead(1)
        auto.run() shouldBe true
        linked.shouldBeEmpty()
        coVerify(exactly = 0) { catalog.byTitle(any()) }
    }

    @Test
    fun `a tracker unlinked by hand stays out, also after a migration`() = runBlocking<Unit> {
        manga = manga.copy(trackers = mapOf(MangaTracker.AniList to "5", MangaTracker.MyAnimeList to "6"))
        auto.onUnlinked(1, 2)
        auto.onRead(1)
        auto.run() shouldBe true
        linked shouldBe listOf(1L to "id:6")

        val old = manga
        manga = manga.copy(id = 2, url = "/2")
        auto.onMigrated(old, manga)
        auto.onUnlinked(2, 1)
        settings.values.toSet() shouldBe setOf("[\"2\"]", "[\"1\",\"2\"]")
        auto.onRead(2)
        starts(1)
    }

    @Test
    fun `offline it waits and goes on later`() = runBlocking<Unit> {
        coEvery { catalog.byTitle(any()) } throws IOException()
        auto.onRead(1)
        auto.run() shouldBe false
        linked.shouldBeEmpty()

        coEvery { catalog.byTitle(any()) } returns listOf(entry(aniList = 5, mal = 6))
        coEvery { mal.search(any()) } throws IOException()
        auto.run() shouldBe false
        linked shouldBe listOf(2L to "id:5")

        tracked = listOf(
            mockk {
                every { trackerId } returns 2
                every { remoteId } returns 5
            },
        )
        coEvery { mal.search("id:6") } returns listOf(TrackSearch().apply { title = "back" })
        coEvery { catalog.byId(MangaTracker.AniList, "5") } returns listOf(entry(aniList = 5, mal = 6))
        auto.run() shouldBe true
        linked shouldBe listOf(2L to "id:5", 1L to "back")
        auto.run() shouldBe true
    }

    @Test
    fun `an entry a tracker no longer has isn't tried again`() = runBlocking<Unit> {
        manga = manga.copy(trackers = mapOf(MangaTracker.AniList to "5", MangaTracker.MyAnimeList to "6"))
        coEvery { aniList.search(any()) } throws HttpException(404)
        auto.onRead(1)
        auto.run() shouldBe true
        linked shouldBe listOf(1L to "id:6")
    }
}
