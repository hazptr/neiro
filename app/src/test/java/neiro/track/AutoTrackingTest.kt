package neiro.track

import android.content.Context
import eu.kanade.domain.track.model.AutoTrackState
import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.tachiyomi.data.track.BaseTracker
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.data.track.model.TrackSearch
import eu.kanade.tachiyomi.network.HttpException
import eu.kanade.tachiyomi.util.system.isOnline
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.runs
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import neiro.db.TestDatabase
import neiro.library.HiddenSeries
import neiro.series.FakeSeriesSettings
import neiro.series.FakeSharedPreferences
import neiro.trackers.MihonTracker
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaTracker
import tachiyomi.domain.track.model.Track
import tachiyomi.domain.track.repository.TrackRepository
import java.io.IOException
import kotlin.time.Instant

class AutoTrackingTest {

    private var manga = Manga.create().copy(
        id = 1,
        title = "Harbour",
        url = "/1",
        favoriteAt = Instant.fromEpochSeconds(1),
        trackers = mapOf(MangaTracker.AniList to "5", MangaTracker.MyAnimeList to "6"),
    )
    private var isRead = true
    private var tracked = emptyList<Track>()
    private val settings = FakeSeriesSettings()
    private val linked = ArrayList<Pair<Long, String>>()
    private val hidden = ArrayList<Long>()
    private val changed = ArrayList<Long>()

    private val aniList = tracker(2)
    private val mal = tracker(1)
    private var loggedIn: List<BaseTracker> = listOf(aniList, mal)
    private val catalog = mockk<MangaBakaCatalog>()
    private val store = AndroidPreferenceStore(FakeSharedPreferences())
    private val trackPreferences = TrackPreferences(store)

    private fun tracker(trackerId: Long): BaseTracker = mockk {
        every { supportsPrivateTracking } returns (trackerId == 2L)
        coEvery { listed(any()) } returns null
        every { id } returns trackerId
        every { name } returns "$trackerId"
        every { isLoggedIn } answers { loggedIn.any { it.id == trackerId } }
        every { isLoggedInFlow } answers { flowOf(isLoggedIn) }
        coEvery { search(any()) } answers {
            val query = firstArg<String>()
            listOf(
                TrackSearch().apply {
                    title = query
                    remote_id = query.removePrefix("id:").toLong()
                },
            )
        }
    }

    private val trackerManager = mockk<TrackerManager> {
        every { get(any<Long>()) } answers { loggedIn.find { it.id == firstArg<Long>() } }
    }
    private val base = TestDatabase(Dispatchers.Unconfined)
    private val tracks = mockk<TrackRepository> { coEvery { getTracksByMangaId(any()) } answers { tracked } }
    private var isIncognito = false
    private val hiddenSeries = HiddenFromSites(mockk { coEvery { await(any()) } answers { isIncognito } }, mockk())
    private val parts = Tracking(
        db = base.db,
        edits = mockk(),
        settings = settings,
        preferences = store,
        trackers = loggedIn.map { MihonTracker(it, trackPreferences) },
        scope = CoroutineScope(Dispatchers.Unconfined),
        tracks = tracks,
        catalog = catalog,
        isHidden = hiddenSeries::isHidden,
    )
    private val said = parts.answers.apply { setLibrary(listOf(2, 1), true) }
    private val context = mockk<Context>()

    private val auto = AutoTracking(
        context = context,
        appScope = CoroutineScope(Dispatchers.Unconfined),
        getManga = mockk { coEvery { await(any<Long>()) } answers { manga.takeIf { it.id == firstArg<Long>() } } },
        getChapters = mockk {
            coEvery { await(any(), any()) } answers { listOf(Chapter.create().copy(read = isRead)) }
        },
        trackPreferences = trackPreferences,
        identity = parts.identity,
        finder = TrackFinder(
            tracks = tracks,
            trackerManager = trackerManager,
            logins = parts.logins,
            wishes = parts.wishes,
            identity = parts.identity,
            hidden = hiddenSeries,
            said = said,
            getLibrary = mockk(),
        ),
        logins = parts.logins,
        said = said,
        wishes = parts.wishes,
        proofs = parts.proofs,
        listEntry = mockk {
            coEvery { keepPrivacy(any(), any()) } just runs
            coEvery { link(any(), any(), any(), any(), any()) } answers {
                linked += firstArg<Tracker>().id to secondArg<TrackSearch>().title
                if (secondArg<TrackSearch>().private) hidden += firstArg<Tracker>().id
                if (arg(3)) changed += firstArg<Tracker>().id
                true
            }
        },
        store = mockk(relaxed = true),
        choices = parts.choices,
        db = base.db,
        preferenceStore = store,
    )

    @BeforeEach
    fun setUp() {
        HiddenSeries.publish(emptySet(), emptySet())
        mockkObject(AutoTrackingWorker.Companion)
        every { AutoTrackingWorker.start(any()) } just runs
        mockkStatic("eu.kanade.tachiyomi.util.system.NetworkExtensionsKt")
        every { context.isOnline() } returns true
        coEvery { catalog.byId(any(), any()) } returns emptyList()
        runBlocking { base.manga(1, manga.url, manga.source) }
    }

    @AfterEach
    fun tearDown() {
        base.close()
        HiddenSeries.reset()
    }

    private fun entry(aniList: Int, mal: Int?) = CatalogEntry(
        id = 9,
        type = "manga",
        source = mapOf(
            "anilist" to CatalogEntry.SourceId(JsonPrimitive(aniList)),
            "my_anime_list" to mal?.let { CatalogEntry.SourceId(JsonPrimitive(it)) },
        ),
    )

    private fun linkedOn(tracker: Long, id: Long) = mockk<Track> {
        every { trackerId } returns tracker
        every { remoteId } returns id
        every { remoteUrl } returns ""
        every { private } returns false
    }

    private fun asked(count: Int) = coVerify(exactly = count) { catalog.byId(any(), any()) }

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
    fun `nothing happens while it's off or asks, in incognito, or with no tracker missing`() = runBlocking<Unit> {
        said.setLibrary(listOf(2, 1), false)
        auto.onRead(1)
        auto.onAdded(1)
        said.setLibrary(listOf(2, 1), true)
        isIncognito = true
        auto.onAdded(1)
        isIncognito = false
        said.setLibrary(listOf(2, 1), false)
        auto.onRead(1)
        said.setLibrary(listOf(2, 1), true)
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
        said.setMangaBaka(true)
        manga = manga.copy(trackers = mapOf(MangaTracker.AniList to " 5 ", MangaTracker.MyAnimeList to "6"))
        auto.onRead(1)
        auto.run() shouldBe AutoTracking.Outcome.DONE
        linked shouldBe listOf(2L to "id:5", 1L to "id:6")
        asked(0)
    }

    @Test
    fun `without an id nothing is looked up`() = runBlocking<Unit> {
        said.setMangaBaka(true)
        for (named in listOf(emptyMap(), mapOf(MangaTracker.AniList to " "), mapOf(MangaTracker.Hikka to "x"))) {
            manga = manga.copy(trackers = named)
            auto.onRead(1)
        }
        // MangaBaka doesn't know this one's, and the last links by itself
        manga = manga.copy(trackers = emptyMap())
        tracked = listOf(linkedOn(5, 3), linkedOn(6, 4))
        auto.onRead(1)
        starts(0)
        auto.run() shouldBe AutoTracking.Outcome.DONE
        linked.shouldBeEmpty()
        asked(0)
    }

    @Test
    fun `an entry the user linked gives the others like an id of the source, only with the switch on`() =
        runBlocking<Unit> {
            coEvery { catalog.byId(MangaTracker.AniList, "5") } returns listOf(entry(aniList = 5, mal = 6))
            manga = manga.copy(trackers = emptyMap())
            tracked = listOf(linkedOn(2, 5))
            auto.onRead(1)
            starts(0)
            said.setMangaBaka(true)
            auto.onRead(1)
            auto.run() shouldBe AutoTracking.Outcome.DONE
            linked shouldBe listOf(1L to "id:6")
            asked(1)
        }

    @Test
    fun `an id the source names gives the others only with the switch on`() = runBlocking<Unit> {
        coEvery { catalog.byId(MangaTracker.AniList, "5") } returns listOf(entry(aniList = 5, mal = 6))
        manga = manga.copy(trackers = mapOf(MangaTracker.AniList to "5"))
        auto.onRead(1)
        auto.run() shouldBe AutoTracking.Outcome.DONE
        linked shouldBe listOf(2L to "id:5")
        asked(0)

        tracked = listOf(linkedOn(2, 5))
        auto.onRead(1)
        starts(1)

        linked.clear()
        said.setMangaBaka(true)
        repeat(2) {
            auto.onRead(1)
            auto.run() shouldBe AutoTracking.Outcome.DONE
        }
        linked shouldBe listOf(1L to "id:6", 1L to "id:6")
        asked(1)
    }

    @Test
    fun `an id on a tracker the user isn't on counts with the switch on`() = runBlocking<Unit> {
        coEvery { catalog.byId(MangaTracker.Kitsu, "3") } returns listOf(entry(aniList = 5, mal = 6))
        manga = manga.copy(trackers = mapOf(MangaTracker.Kitsu to "3"))
        auto.onRead(1)
        starts(0)
        said.setMangaBaka(true)
        auto.onRead(1)
        auto.run() shouldBe AutoTracking.Outcome.DONE
        linked shouldBe listOf(2L to "id:5", 1L to "id:6")
    }

    @Test
    fun `where the user linked another entry than the source names the others stay out`() = runBlocking<Unit> {
        said.setMangaBaka(true)
        coEvery { catalog.byId(any(), any()) } answers { listOf(entry(aniList = secondArg<String>().toInt(), mal = 6)) }
        manga = manga.copy(trackers = mapOf(MangaTracker.AniList to "5"))
        tracked = listOf(linkedOn(2, 7))
        auto.onRead(1)
        auto.run() shouldBe AutoTracking.Outcome.DONE
        linked.shouldBeEmpty()
        asked(0)
    }

    @Test
    fun `a tracker unlinked by hand stays out, also after the next one`() = runBlocking<Unit> {
        tracked = listOf(linkedOn(1, 6))
        auto.onUnlinked(1, 2)
        tracked = emptyList()
        auto.onRead(1)
        auto.run() shouldBe AutoTracking.Outcome.DONE
        linked shouldBe listOf(1L to "id:6")

        auto.onUnlinked(1, 1)
        settings.all.values.toSet() shouldBe setOf("[\"1\",\"2\",\"all\"]")
        auto.onRead(1)
        starts(1)
    }

    @Test
    fun `offline it waits and goes on later`() = runBlocking<Unit> {
        said.setMangaBaka(true)
        manga = manga.copy(trackers = mapOf(MangaTracker.AniList to "5"))
        coEvery { catalog.byId(any(), any()) } throws IOException()
        auto.onRead(1)
        auto.run() shouldBe AutoTracking.Outcome.LATER
        // The source's own needs nobody else
        linked shouldBe listOf(2L to "id:5")
        tracked = listOf(linkedOn(2, 5))

        coEvery { catalog.byId(any(), any()) } returns listOf(entry(aniList = 5, mal = 6))
        coEvery { mal.search(any()) } throws IOException()
        auto.run() shouldBe AutoTracking.Outcome.LATER
        linked shouldBe listOf(2L to "id:5")

        coEvery { mal.search("id:6") } returns listOf(
            TrackSearch().apply {
                title = "back"
                remote_id = 6
            },
        )
        auto.run() shouldBe AutoTracking.Outcome.DONE
        linked shouldBe listOf(2L to "id:5", 1L to "back")
        auto.run() shouldBe AutoTracking.Outcome.DONE
    }

    @Test
    fun `an entry a tracker no longer has isn't tried again`() = runBlocking<Unit> {
        coEvery { aniList.search(any()) } throws HttpException(404)
        auto.onRead(1)
        auto.run() shouldBe AutoTracking.Outcome.DONE
        linked shouldBe listOf(1L to "id:6")
    }

    private fun picks() = runBlocking { auto.picks(1).first() }

    @Test
    fun `a pick stays while its series can't be read, and isn't put on meanwhile`() = runBlocking<Unit> {
        auto.track(1, listOf(Pick(2, "5")))
        base.exec("ALTER TABLE manga RENAME TO unreadable")
        auto.dropStrays()
        auto.run() shouldBe AutoTracking.Outcome.LATER
        picks().size shouldBe 1
        linked.shouldBeEmpty()
    }

    @Test
    fun `what was picked is linked, also while series aren't tracked by themselves`() = runBlocking<Unit> {
        said.setLibrary(listOf(2, 1), false)
        auto.track(1, listOf(Pick(2, "5"), Pick(1, "6")))
        starts(1)
        linked.shouldBeEmpty()
        picks().size shouldBe 2
        auto.run() shouldBe AutoTracking.Outcome.DONE
        linked shouldBe listOf(2L to "id:5", 1L to "id:6")
        picks().shouldBeEmpty()
    }

    @Test
    fun `one tracker failing holds up no other, and is told of once`() = runBlocking<Unit> {
        coEvery { aniList.search(any()) } throws IOException()
        auto.track(1, listOf(Pick(2, "5"), Pick(1, "6")))
        auto.run() shouldBe AutoTracking.Outcome.LATER
        linked shouldBe listOf(1L to "id:6")
        picks().map { it.trackerId to it.hasFailed } shouldBe listOf(2L to false)

        // The first did something
        repeat(4) { auto.run() shouldBe AutoTracking.Outcome.LATER }
        auto.run() shouldBe AutoTracking.Outcome.FAILED
        picks().map { it.trackerId to it.hasFailed } shouldBe listOf(2L to true)
        // Nothing is left to try
        auto.run() shouldBe AutoTracking.Outcome.DONE
        auto.forgetFailed(1)
        picks().shouldBeEmpty()
    }

    @Test
    fun `an entry that is gone fails at once, one of a series that is gone is dropped`() = runBlocking<Unit> {
        coEvery { aniList.search(any()) } returns emptyList()
        auto.track(1, listOf(Pick(2, "5")))
        auto.run() shouldBe AutoTracking.Outcome.DONE
        picks().single().hasFailed shouldBe true

        manga = manga.copy(id = 2)
        base.exec("DELETE FROM manga WHERE id = 1")
        auto.track(1, listOf(Pick(1, "6")))
        auto.run() shouldBe AutoTracking.Outcome.DONE
        picks().shouldBeEmpty()
        linked.shouldBeEmpty()
    }

    @Test
    fun `one picked outside the library is linked, private and in place of another as the user said`() =
        runBlocking<Unit> {
            manga = manga.copy(favoriteAt = null)
            auto.track(1, listOf(Pick(2, "5", isPrivate = true), Pick(1, "6")))
            // Picked anew before the first was linked
            auto.track(1, listOf(Pick(1, "7", isChange = true)))
            auto.run() shouldBe AutoTracking.Outcome.DONE
            linked shouldBe listOf(2L to "id:5", 1L to "id:7")
            hidden shouldBe listOf(2L)
            changed shouldBe listOf(1L)
        }

    @Test
    fun `a series it was tried for in vain is known to have failed`() = runBlocking<Unit> {
        coEvery { aniList.search(any()) } returns emptyList()
        coEvery { mal.search(any()) } throws IOException()
        auto.onRead(1)
        auto.run() shouldBe AutoTracking.Outcome.LATER
        auto.failed.get().shouldBeEmpty()
        repeat(4) { auto.run() }
        auto.failed.get() shouldBe setOf("1")

        auto.failed.set(emptySet())
        coEvery { mal.search(any()) } returns emptyList()
        auto.run() shouldBe AutoTracking.Outcome.DONE
        auto.failed.get() shouldBe setOf("1")
    }
}
