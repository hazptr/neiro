package neiro.track

import android.content.Context
import android.net.Network
import eu.kanade.domain.source.interactor.GetIncognitoState
import eu.kanade.domain.track.model.toDomainTrack
import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.tachiyomi.data.track.BaseTracker
import eu.kanade.tachiyomi.data.track.DeletableTracker
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.data.track.model.TrackSearch
import eu.kanade.tachiyomi.util.system.connectivityManager
import eu.kanade.tachiyomi.util.system.isOnline
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.runs
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.serialization.json.JsonPrimitive
import mihon.domain.source.interactor.UpdateMangaFromRemote
import neiro.data.db.NeiroDb
import neiro.library.HiddenSeries
import neiro.library.SeriesKey
import neiro.series.FakeSharedPreferences
import neiro.series.SeriesSettings
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.domain.manga.interactor.GetLibraryManga
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaTracker
import tachiyomi.domain.track.interactor.GetTracks
import tachiyomi.domain.track.model.Track
import tachiyomi.domain.track.repository.TrackRepository
import tachiyomi.i18n.MR
import java.io.IOException
import java.net.UnknownHostException
import kotlin.time.Duration
import kotlin.time.Instant
import eu.kanade.tachiyomi.data.database.models.Track as DbTrack

/**
 * Everything around tracking, in memory: the library, the links, three trackers with the user's lists, and MangaBaka.
 * Nothing here reaches a site. The app's own work runs on [dispatcher]. Links are made when [work] is called.
 */
class TrackingWorld(dispatcher: CoroutineDispatcher) : AutoCloseable {

    val appScope = CoroutineScope(dispatcher)

    val series = MutableStateFlow<Map<Long, Manga>>(emptyMap())
    val links = MutableStateFlow<List<Track>>(emptyList())
    val unread = HashSet<Long>()
    val lastRead = HashMap<Long, Instant>()
    val incognito = MutableStateFlow(false)
    var isOnline = true

    /** The connection there is: another one after it went and came back. */
    var network = mockk<Network>()

    /** The user's lists: how each entry stands there, by tracker and id. */
    val lists = HashMap<Long, MutableMap<Long, DbTrack>>()

    /** The ids of the entries on each list. */
    val listed: Map<Long, Set<Long>> get() = lists.mapValues { it.value.keys.toSet() }

    /** Puts the entry [remoteId] on the list of [tracker] or changes it there, as on the site. */
    fun onList(tracker: Long, remoteId: Long, change: DbTrack.() -> Unit = {}) {
        val list = lists.getOrPut(tracker) { HashMap() }
        list[remoteId] = (list[remoteId] ?: DbTrack.create(tracker).apply { remote_id = remoteId }).apply(change)
    }

    /** The trackers whose list was read, each time. */
    val reads = ArrayList<Long>()

    /** The trackers that don't answer. */
    val broken = HashSet<Long>()

    /** The trackers that turn a new entry down, by what they throw, and each time one was asked to make one. */
    val refusing = HashMap<Long, () -> Exception?>()
    val tries = ArrayList<Long>()

    /** The trackers whose login is gone. */
    val loggedOut = HashSet<Long>()

    /** What a tracker finds for words. */
    val searches = HashMap<Long, List<TrackSearch>>()

    val aniList = tracker(2, "AniList")
    val mal = tracker(1, "MyAnimeList")
    val shikimori = tracker(4, "Shikimori")
    private val sites = listOf(aniList, mal, shikimori)

    /** Those the user is logged in to, in any order: the app has its own ([ORDER]). */
    val loggedIn = MutableStateFlow<List<BaseTracker>>(listOf(aniList))

    /** What MangaBaka was asked, by id or by name. */
    val asked = ArrayList<String>()
    var byId: suspend (MangaTracker, String) -> List<MangaBakaCatalog.Entry> = { _, _ -> emptyList() }
    var byName: suspend (String) -> List<MangaBakaCatalog.Entry> = { emptyList() }

    val preferences = FakeSharedPreferences(tellsAtOnce = true)
    val store = AndroidPreferenceStore(preferences)
    private val settingsNow = MutableStateFlow<Map<Pair<SeriesKey, String>, String>>(emptyMap())

    private fun tracker(trackerId: Long, called: String) =
        mockk<BaseTracker>(moreInterfaces = arrayOf(DeletableTracker::class)) {
            every { id } returns trackerId
            every { name } returns called
            every { isLoggedIn } answers { trackerId !in loggedOut }
            every { supportsPrivateTracking } returns (trackerId in PRIVATE)
            every { getStatusList() } returns WORDS.keys.toList()
            every { getStatus(any()) } answers { WORDS[firstArg()] }
            every { getScoreList() } returns (0..10).map { "$it" }
            every { indexToScore(any()) } answers { firstArg<Int>().toDouble() }
            every { displayScore(any()) } answers { "${firstArg<Track>().score}" }
            every { get10PointScore(any()) } answers { firstArg<Track>().score }
            coEvery { search(any()) } coAnswers {
                if (trackerId in broken) throw UnknownHostException()
                val id = firstArg<String>().removePrefix("id:").toLongOrNull()
                if (id == null) searches[trackerId].orEmpty() else listOf(found(trackerId, id))
            }
            coEvery { listed(any()) } answers {
                reads += trackerId
                if (trackerId in broken) throw UnknownHostException()
                lists[trackerId]?.get(firstArg<DbTrack>().remote_id)
            }
            coEvery { bind(any(), any()) } answers {
                tries += trackerId
                refusing[trackerId]?.invoke()?.let { throw it }
                put(firstArg())
            }
            coEvery { update(any(), any()) } answers { put(firstArg()) }
            coEvery { setRemoteStatus(any(), any()) } answers {
                keep(put(firstArg<DbTrack>().apply { status = secondArg() }))
            }
            coEvery { setRemoteScore(any(), any()) } answers {
                keep(put(firstArg<DbTrack>().apply { score = secondArg<String>().toDouble() }))
            }
            coEvery { (this@mockk as DeletableTracker).delete(any()) } answers {
                if (trackerId in broken) throw UnknownHostException()
                lists[trackerId]?.remove(firstArg<Track>().remoteId)
            }
        }

    /** All of an entry is sent at once. */
    private fun put(entry: DbTrack): DbTrack {
        onList(entry.tracker_id, entry.remote_id) {
            copyPersonalFrom(entry)
        }
        return entry
    }

    private fun keep(entry: DbTrack) {
        links.value = links.value.filterNot { it.mangaId == entry.manga_id && it.trackerId == entry.tracker_id } +
            entry.toDomainTrack(idRequired = false)!!
    }

    fun found(tracker: Long, id: Long, called: String = "Harbour") = TrackSearch.create(tracker).apply {
        title = called
        remote_id = id
        tracking_url = ""
        publishing_type = "Manga"
        start_date = "2019-04-01"
        cover_url = "cover"
    }

    val getManga = mockk<GetManga> {
        coEvery { await(any<Long>()) } answers { series.value[firstArg()] }
        every { subscribe(any<Long>()) } answers {
            val id = firstArg<Long>()
            series.mapNotNull { it[id] }
        }
    }
    private val getChapters = mockk<GetChaptersByMangaId> {
        coEvery { await(any(), any()) } answers {
            listOf(Chapter.create().copy(read = firstArg<Long>() !in unread))
        }
    }
    private val getLibrary = mockk<GetLibraryManga> {
        coEvery { await() } answers {
            series.value.values.filter { it.favorite }.map {
                LibraryManga(it, emptyList(), 10, if (it.id in unread) 0 else 1, 0, null, null, lastRead[it.id])
            }
        }
    }
    private val repository = mockk<TrackRepository> {
        coEvery { getTracks() } answers { links.value }
        coEvery { getTracksByMangaId(any()) } answers { links.value.filter { it.mangaId == firstArg<Long>() } }
        every { getTracksByMangaIdAsFlow(any()) } answers {
            val id = firstArg<Long>()
            links.map { all -> all.filter { it.mangaId == id } }
        }
        coEvery { upsert(any()) } answers {
            val new = firstArg<Track>()
            links.value = links.value.filterNot { it.mangaId == new.mangaId && it.trackerId == new.trackerId } + new
        }
        coEvery { delete(any(), any()) } answers {
            links.value = links.value.filterNot { it.mangaId == firstArg<Long>() && it.trackerId == secondArg<Long>() }
        }
    }
    val settings = mockk<SeriesSettings> {
        every { get(any(), any()) } answers { settingsNow.value[firstArg<SeriesKey>() to secondArg()] }
        every { set(any(), any(), any()) } answers {
            val slot = firstArg<SeriesKey>() to secondArg<String>()
            val value = thirdArg<String?>()
            settingsNow.value = if (value == null) settingsNow.value - slot else settingsNow.value + (slot to value)
        }
        every { changes() } answers { settingsNow.map { } }
    }
    private val getIncognito = mockk<GetIncognitoState> {
        coEvery { await(any()) } answers { incognito.value }
        every { subscribe(any()) } returns incognito
    }
    val trackerManager = mockk<TrackerManager> {
        every { loggedInTrackers() } answers {
            loggedIn.value.filter { it.id !in loggedOut }.sortedBy { ORDER.indexOf(it.id) }
        }
        every { loggedInTrackersFlow() } returns loggedIn
        every { get(any<Long>()) } answers { sites.find { it.id == firstArg<Long>() } }
    }
    var restsFor = Duration.ZERO
    private val catalog = mockk<MangaBakaCatalog> {
        every { restsFor } answers { this@TrackingWorld.restsFor }
        coEvery { byId(any(), any()) } coAnswers {
            asked += "${firstArg<MangaTracker>().name} ${secondArg<String>()}"
            this@TrackingWorld.byId(firstArg(), secondArg())
        }
        coEvery { search(any()) } coAnswers {
            asked += firstArg<String>()
            byName(firstArg())
        }
    }
    private val context = mockk<Context>()

    private val updateFromRemote = mockk<UpdateMangaFromRemote> {
        coEvery { this@mockk.invoke(any<Manga>(), any(), any(), any(), any()) } returns Result.failure(IOException())
    }

    private val listEntry = ListEntry(repository, getChapters, mockk { coEvery { await(any()) } returns emptyList() })
    val said = TrackingAnswers(store, trackerManager)
    val finder = TrackFinder(repository, trackerManager, settings, getIncognito, catalog, said, getLibrary, store)
    val matched = MatchedLinks(settings, mockk<NeiroDb>(relaxed = true))
    val trackPreferences = TrackPreferences(store)
    val auto = AutoTracking(
        context = context,
        appScope = appScope,
        getManga = getManga,
        getChapters = getChapters,
        trackPreferences = trackPreferences,
        seriesSettings = settings,
        finder = finder,
        said = said,
        matched = matched,
        listEntry = listEntry,
        preferenceStore = store,
    )
    private val sourceAsked = mockk<SourceAsked> {
        coEvery { isAsked(any()) } returns false
        coEvery { isKnown(any()) } returns true
    }
    val titles = TitleLookup(context, getManga, finder, catalog, updateFromRemote, sourceAsked, appScope, store)
    val app = SeriesTrackings(
        context = context,
        getManga = getManga,
        getTracks = GetTracks(repository),
        getChapters = getChapters,
        getIncognito = getIncognito,
        trackerManager = trackerManager,
        settings = settings,
        said = said,
        finder = finder,
        titles = titles,
        auto = auto,
        matched = matched,
        changes = ListChanges(finder, getChapters),
        catalog = catalog,
        shown = SeriesTracks(trackerManager),
        appScope = appScope,
    )

    /** Whether there is work for the worker, and whether it runs. */
    var isWorkWaiting = false
    val isRunning = MutableStateFlow(false)

    init {
        HiddenSeries.publish(emptySet(), emptySet())
        mockkObject(AutoTrackingWorker.Companion)
        every { AutoTrackingWorker.start(any()) } answers { isWorkWaiting = true }
        every { AutoTrackingWorker.isRunning(any()) } returns isRunning
        mockkStatic("eu.kanade.tachiyomi.util.system.NetworkExtensionsKt")
        every { context.isOnline() } answers { isOnline }
        every { context.connectivityManager } returns mockk { every { activeNetwork } answers { network } }
    }

    override fun close() {
        HiddenSeries.reset()
    }

    fun link(mangaId: Long, tracker: Long, remoteId: Long, isPrivate: Boolean = false) =
        Track(0, mangaId, tracker, remoteId, null, "", 0.0, 0, 1, 0.0, "", null, null, isPrivate)

    fun manga(id: Long, vararg ids: Pair<MangaTracker, String>, called: String = "Harbour") = Manga.create().copy(
        id = id,
        source = 9,
        url = "/$id",
        title = called,
        favoriteAt = Instant.fromEpochSeconds(1),
        trackers = ids.toMap(),
    )

    fun has(vararg manga: Manga) {
        series.value += manga.associateBy { it.id }
    }

    /** An entry of MangaBaka's. */
    fun entry(
        aniList: Int? = null,
        mal: Int? = null,
        shikimori: Int? = null,
        called: String = "Harbour",
        id: Long = 9,
        type: String = "manga",
    ) = MangaBakaCatalog.Entry(
        id = id,
        type = type,
        title = called,
        source = mapOf("anilist" to aniList, "my_anime_list" to mal, "shikimori" to shikimori)
            .mapValues { (_, id) -> id?.let { MangaBakaCatalog.SourceId(JsonPrimitive(it)) } },
    )

    /** The links of the series [mangaId], as tracker to entry. */
    fun linked(mangaId: Long = 1): Map<Long, Long> =
        links.value.filter { it.mangaId == mangaId }.associate { it.trackerId to it.remoteId }

    suspend fun work(): AutoTracking.Outcome {
        isWorkWaiting = false
        return auto.run()
    }

    private companion object {
        /** The trackers' ids in the order of the app's own list. */
        val ORDER: List<Long> = TrackerManager(
            myAnimeList = mockk { every { id } returns 1 },
            aniList = mockk { every { id } returns 2 },
            kitsu = mockk { every { id } returns 3 },
            shikimori = mockk { every { id } returns 4 },
            bangumi = mockk { every { id } returns 5 },
            komga = mockk { every { id } returns 6 },
            mangaUpdates = mockk { every { id } returns 7 },
            kavita = mockk { every { id } returns 8 },
            suwayomi = mockk { every { id } returns 9 },
            hikka = mockk { every { id } returns 10 },
            animePlanet = mockk { every { id } returns 1001 },
            mangaBaka = mockk { every { id } returns 11 },
            comick = mockk { every { id } returns 12 },
        ).trackers.map { it.id }

        /** Those with private entries. */
        val PRIVATE = setOf(2L)
        val WORDS = mapOf(1L to MR.strings.reading, 2L to MR.strings.completed)
    }
}
