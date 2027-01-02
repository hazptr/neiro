package neiro.track

import android.content.Context
import android.net.Network
import eu.kanade.domain.source.interactor.GetIncognitoState
import eu.kanade.domain.source.service.SourcePreferences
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import mihon.core.common.MangaOrdinal
import mihon.domain.source.interactor.UpdateMangaFromRemote
import mihon.domain.source.models.RemoteMangaUpdate
import neiro.category.CategoryParents
import neiro.category.NestRow
import neiro.db.TestDatabase
import neiro.details.Edit
import neiro.details.asGiven
import neiro.details.edited
import neiro.details.sourceTitle
import neiro.library.HiddenSeries
import neiro.network.networkChanges
import neiro.series.FakeSeriesSettings
import neiro.series.FakeSharedPreferences
import neiro.trackers.MihonTracker
import neiro.trackers.Tracker
import neiro.trackers.siteOf
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.domain.manga.interactor.GetLibraryManga
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaTracker
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.track.interactor.GetTracks
import tachiyomi.domain.track.model.Track
import tachiyomi.domain.track.repository.TrackRepository
import tachiyomi.i18n.MR
import java.io.IOException
import java.net.UnknownHostException
import kotlin.reflect.KClass
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import eu.kanade.tachiyomi.data.database.models.Track as DbTrack

/**
 * Everything around tracking, in memory: the library, the links, three trackers with the user's lists, and MangaBaka.
 * Nothing here reaches a site. The app's own work runs on [dispatcher]. Links are made when [work] or [scanned] is called.
 * The app's tables have the series and links too, for what asks those.
 */
class TrackingWorld(
    dispatcher: CoroutineDispatcher,
    val preferences: FakeSharedPreferences = FakeSharedPreferences(tellsAtOnce = true),
) : AutoCloseable {

    val appScope = CoroutineScope(dispatcher)
    private val base = TestDatabase(Dispatchers.Unconfined)

    val series = MutableStateFlow<Map<Long, Manga>>(emptyMap())
    val links = MutableStateFlow<List<Track>>(emptyList())
    val unread = HashSet<Long>()
    val lastRead = HashMap<Long, Instant>()

    /** The categories of a series, by its id. */
    val categories = HashMap<Long, List<Long>>()

    /** How far the user has read a series, by its id. */
    val readTo = HashMap<Long, Double>()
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

    /** The user logged in to [tracker] as [name]. */
    fun logIn(tracker: BaseTracker, name: String) = trackPreferences.setCredentials(tracker, name, "password of $name")

    /** What a tracker finds for words. */
    val searches = HashMap<Long, List<TrackSearch>>()

    val aniList = tracker(2, "AniList")
    val mal = tracker(1, "MyAnimeList")
    val shikimori = tracker(4, "Shikimori")
    val animePlanet = mockedTracker<AnimePlanet>(AnimePlanet.ID, "Anime-Planet")

    /** MangaBaka has no ids for this one. */
    val bangumi = tracker(5, "Bangumi")
    private val sites = listOf(aniList, mal, shikimori, animePlanet, bangumi)

    /** Those the user is logged in to, in any order: the app has its own ([ORDER]). */
    val loggedIn = MutableStateFlow<List<BaseTracker>>(listOf(aniList))

    /** What MangaBaka was asked, by id or by name. */
    val asked = ArrayList<String>()
    var byId: suspend (MangaTracker, String) -> List<CatalogEntry> = { _, _ -> emptyList() }
    var byName: suspend (String) -> List<CatalogEntry> = { emptyList() }

    val store = AndroidPreferenceStore(preferences)

    private fun tracker(trackerId: Long, called: String): BaseTracker =
        mockedTracker<BaseTracker>(trackerId, called, DeletableTracker::class)

    private inline fun <reified T : BaseTracker> mockedTracker(
        trackerId: Long,
        called: String,
        vararg more: KClass<*>,
    ): T = mockk<T>(moreInterfaces = more) {
        every { id } returns trackerId
        every { name } returns called
        every { isLoggedIn } answers { trackerId !in loggedOut && loggedIn.value.any { it.id == trackerId } }
        every { isLoggedInFlow } answers { loggedIn.map { isLoggedIn } }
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
            val id = firstArg<Long>()
            listOf(Chapter.create().copy(read = id !in unread, number = MangaOrdinal.parse("${readTo[id] ?: 0.0}")))
        }
    }
    private val getLibrary = mockk<GetLibraryManga> {
        coEvery { await() } answers {
            series.value.values.filter { it.favorite }.map {
                LibraryManga(
                    it,
                    categories[it.id] ?: listOf(0),
                    10,
                    if (it.id in
                        unread
                    ) {
                        0
                    } else {
                        1
                    },
                    0,
                    null,
                    null,
                    lastRead[it.id],
                )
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
        coEvery { upsert(any()) } coAnswers {
            val new = firstArg<Track>()
            links.value = links.value.filterNot { it.mangaId == new.mangaId && it.trackerId == new.trackerId } + new
            base.db.transaction {
                dropLink(new.mangaId, new.trackerId)
                putLink(new)
            }
        }
        coEvery { delete(any(), any()) } coAnswers {
            links.value = links.value.filterNot { it.mangaId == firstArg<Long>() && it.trackerId == secondArg<Long>() }
            base.db.transaction { dropLink(firstArg(), secondArg()) }
        }
    }
    val settings = FakeSeriesSettings()
    private val getIncognito = mockk<GetIncognitoState> {
        coEvery { await(any()) } answers { incognito.value }
        every { subscribe(any()) } returns incognito
    }
    val trackerManager = mockk<TrackerManager> {
        every { get(any<Long>()) } answers { sites.find { it.id == firstArg<Long>() } }
    }
    private val hidden = HiddenFromSites(getIncognito, SourcePreferences(AndroidPreferenceStore(preferences)))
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
        coEvery { called(any()) } coAnswers {
            asked += firstArg<String>()
            byName(firstArg())
        }
    }
    private val context = mockk<Context>()

    /** What sources say to a series, by its id: the ids they name, none, or an error. */
    var bySource: suspend (Long) -> Map<MangaTracker, String> = { throw IOException() }
    val sourcesAsked = ArrayList<Long>()

    private val updateFromRemote = mockk<UpdateMangaFromRemote> {
        coEvery { this@mockk.invoke(any<Manga>(), any(), any(), any(), any()) } coAnswers {
            val manga = firstArg<Manga>()
            sourcesAsked += manga.id
            try {
                val ids = bySource(manga.id)
                if (ids.isEmpty()) parts.sourceAsked.add(manga.id) else has(manga.copy(trackers = ids))
                Result.success(RemoteMangaUpdate(manga, emptyList()))
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    private val listEntry = ListEntry(repository, getChapters, mockk { coEvery { await(any()) } returns emptyList() })
    val trackPreferences = TrackPreferences(store)
    private val parts = parts()
    val logins = parts.logins
    val said = parts.answers
    val finder = TrackFinder(
        tracks = repository,
        trackerManager = trackerManager,
        logins = logins,
        wishes = parts.wishes,
        identity = parts.identity,
        hidden = hidden,
        said = said,
        getLibrary = getLibrary,
    )
    val identity = parts.identity
    val wishes = parts.wishes
    val proofs = parts.proofs
    val scans = parts.scans
    val choices = parts.choices
    val auto = AutoTracking(
        context = context,
        appScope = appScope,
        getManga = getManga,
        getChapters = getChapters,
        trackPreferences = trackPreferences,
        identity = identity,
        finder = finder,
        logins = logins,
        said = said,
        wishes = wishes,
        proofs = proofs,
        listEntry = listEntry,
        store = scans,
        choices = choices,
        db = base.db,
        preferenceStore = store,
    )
    private val sourceAsked = mockk<SourceAsked> {
        coEvery { isAsked(any()) } returns false
        coEvery { isKnown(any()) } returns true
    }
    val titles = TitleLookup(context, getManga, finder, identity, updateFromRemote, sourceAsked, appScope)
    private val sourceManager = mockk<SourceManager> { coEvery { this@mockk.get(any()) } returns mockk() }
    val untracked = mockk<Untracked>(relaxed = true)
    val app = SeriesTrackings(
        context = context,
        getManga = getManga,
        getTracks = GetTracks(repository),
        getChapters = getChapters,
        getIncognito = getIncognito,
        logins = logins,
        said = said,
        finder = finder,
        identity = identity,
        titles = titles,
        auto = auto,
        wishes = wishes,
        proofs = proofs,
        changes = ListChanges(finder, getChapters),
        catalog = catalog,
        shown = SeriesTracks(trackerManager, logins),
        scans = scans,
        choices = choices,
        appScope = appScope,
    )

    /** Whether there is work for the worker, and whether it runs; and the same for a scan's. */
    var isWorkWaiting = false
    private val scanWaiting = MutableStateFlow(false)
    var isScanWaiting by scanWaiting::value
    val isRunning = MutableStateFlow(false)

    init {
        HiddenSeries.publish(emptySet(), emptySet())
        mockkObject(AutoTrackingWorker.Companion)
        every { AutoTrackingWorker.start(any()) } answers { isWorkWaiting = true }
        every { AutoTrackingWorker.isRunning(any()) } returns isRunning
        mockkObject(ScanWorker.Companion)
        every { ScanWorker.start(any()) } answers { isScanWaiting = true }
        every { ScanWorker.goOn(any()) } answers { isScanWaiting = true }
        every { ScanWorker.cancel(any()) } answers { isScanWaiting = false }
        mockkStatic("eu.kanade.tachiyomi.util.system.NetworkExtensionsKt", "neiro.network.NetworkChangesKt")
        every { context.networkChanges() } returns emptyFlow()
        every { context.isOnline() } answers { isOnline }
        every { context.connectivityManager } returns mockk { every { activeNetwork } answers { network } }
    }

    private val parents = CategoryParents(base.db)

    /** Made last, as it looks at once whether one is to go on. */
    var scan = scan()
        private set

    private fun scan() = LibraryScan(
        context = context,
        appScope = appScope,
        getManga = getManga,
        logins = logins,
        said = said,
        wishes = wishes,
        finder = finder,
        sources = ScanSources(base.db, sourceManager, getManga, finder, said, parts.sourceAsked, updateFromRemote),
        identity = identity,
        hidden = hidden,
        auto = auto,
        store = scans,
        choices = choices,
        untracked = untracked,
        within = TrackingBindings.providesCategoriesWithin(parents),
        preferenceStore = store,
    )

    /** Tracking's own parts, as the app has them once it is opened again. */
    fun parts(): Tracking {
        val trackers = sites.sortedBy { ORDER.indexOf(it.id) }.map { MihonTracker(it, trackPreferences) }
        return Tracking(base.db, base.edits, settings, store, trackers, appScope, repository, catalog, hidden::isHidden)
    }

    /** The app was closed and is opened again. */
    fun reopen() {
        scan = scan()
    }

    override fun close() {
        base.close()
        HiddenSeries.reset()
    }

    fun link(mangaId: Long, tracker: Long, remoteId: Long, isPrivate: Boolean = false) =
        Track(0, mangaId, tracker, remoteId, null, "", 0.0, 0.0, 0, 0, 1, 0.0, "", null, null, isPrivate)

    fun manga(id: Long, vararg ids: Pair<MangaTracker, String>, called: String = "Harbour") = Manga.create().copy(
        id = id,
        source = 9,
        url = "/$id",
        title = called,
        author = AUTHOR,
        favoriteAt = Instant.fromEpochSeconds(1),
        trackers = ids.toMap(),
    )

    fun has(vararg manga: Manga) {
        series.value += manga.associateBy { it.id }
        runBlocking { base.db.transaction { manga.forEach { putInTable(it) } } }
    }

    /** The user gives the series [mangaId] a [title], null for its source's. */
    suspend fun retitle(mangaId: Long, title: String?) {
        base.edits.change(mangaId) { it.copy(title = title?.let { own -> Edit(own) }) }
        val manga = series.value.getValue(mangaId).asGiven()
        series.value += mangaId to manga.edited(base.edits.edits()[mangaId])
    }

    /** What MangaBaka said to ids is too long ago. */
    suspend fun forgetAnswers() {
        val _ = base.exec("DELETE FROM neiro_series_work")
    }

    /** The title of the series [mangaId] in Mihon's column. */
    suspend fun storedTitle(mangaId: Long): String? =
        base.column("SELECT remote_title FROM manga WHERE id = $mangaId").single()

    private suspend fun putInTable(manga: Manga) {
        base.exec("DELETE FROM manga WHERE id = ? AND source_id != ?", manga.id, manga.source)
        if (base.column("SELECT id FROM manga WHERE id = ${manga.id}").isEmpty()) {
            base.manga(manga.id, manga.url, manga.source)
            base.chapter(manga.id, manga.id)
            base.exec("UPDATE chapter SET remote_number = ? WHERE id = ?", "$CHAPTERS", manga.id)
        }
        base.exec(
            "UPDATE manga SET remote_url = ?, remote_title = ?, remote_trackers = ?, user_favorite_at = ?, remote_memo = CAST('{}' AS BLOB) WHERE id = ?",
            manga.url,
            manga.sourceTitle,
            Json.encodeToString(manga.trackers.mapKeys { it.key.key }),
            manga.favoriteAt?.toEpochMilliseconds(),
            manga.id,
        )
    }

    /** Has the app's table say what [links] does, also where a test set those. */
    suspend fun storeLinks() = base.db.transaction {
        base.exec("DELETE FROM manga_track")
        links.value.forEach { putLink(it) }
    }

    private suspend fun putLink(link: Track) = base.exec(
        """
        INSERT INTO manga_track(manga_id, tracker_id, remote_id, remote_url, title, last_read_chapter,
            total_chapters, last_read_volume, total_volumes, status, score, private) VALUES (?, ?, ?, '', '', 0, 0, 0, 0, 0, 0, 0)
        """,
        link.mangaId,
        link.trackerId,
        link.remoteId,
    )

    private suspend fun dropLink(mangaId: Long, trackerId: Long) =
        base.exec("DELETE FROM manga_track WHERE manga_id = ? AND tracker_id = ?", mangaId, trackerId)

    /** Runs [command] on the app's database, as if time had passed. */
    suspend fun sql(command: String, vararg args: Any?) = base.db.transaction { base.exec(command, *args) }

    /** An entry of MangaBaka's. */
    fun entry(
        aniList: Int? = null,
        mal: Int? = null,
        shikimori: Int? = null,
        called: String = "Harbour",
        id: Long = 9,
        type: String = "manga",
        by: String? = AUTHOR,
        chapters: Int? = CHAPTERS,
    ) = CatalogEntry(
        id = id,
        type = type,
        title = called,
        authors = listOfNotNull(by),
        totalChapters = chapters?.let(::JsonPrimitive),
        source = mapOf("anilist" to aniList, "my_anime_list" to mal, "shikimori" to shikimori)
            .mapValues { (_, id) -> id?.let { CatalogEntry.SourceId(JsonPrimitive(it)) } },
    )

    /** The links of the series [mangaId], as tracker to entry. */
    fun linked(mangaId: Long = 1): Map<Long, Long> =
        links.value.filter { it.mangaId == mangaId }.associate { it.trackerId to it.remoteId }

    suspend fun work(): AutoTracking.Outcome {
        isWorkWaiting = false
        return auto.run()
    }

    /** He read a chapter of each of the series [ids], and what that brings in line is there. */
    suspend fun read(vararg ids: Long) {
        val before = appScope.coroutineContext.job.children.toSet()
        ids.forEach(auto::onRead)
        (appScope.coroutineContext.job.children.toSet() - before).joinAll()
    }

    /** Goes on with the scan. */
    suspend fun scanned(longest: Duration = 1.minutes): AutoTracking.Outcome {
        isScanWaiting = false
        return scan.run(longest)
    }

    /** Scans the library, from start to end. */
    suspend fun scanAll(): AutoTracking.Outcome {
        begun { scan.start() }
        return scanned()
    }

    /** From now on the scan's worker runs each time it is asked for, as in the app: nobody else says when a new login does. */
    fun worksByItself() {
        every { ScanWorker.start(any()) } answers {
            val _ = appScope.launch { scan.run(1.minutes) }
        }
    }

    /** Waits until the scan's worker is asked for, whoever does it: a scan begins on the database's own time. */
    suspend fun scanAskedFor() {
        val _ = scanWaiting.first { it }
    }

    /** What [start] gives, once the scan it asked for has begun. */
    suspend fun <T> begun(start: () -> T): T {
        val others = appScope.coroutineContext.job.children.toSet()
        return start().also { (appScope.coroutineContext.job.children.toSet() - others).forEach { it.join() } }
    }

    /** Puts the categories [under] the one with the id [parent]. */
    suspend fun nest(parent: Long, vararg under: Long) {
        (listOf(parent) + under.toList()).forEach { base.category(it) }
        check(parents.store(listOf(NestRow(parent, null)) + under.map { NestRow(it, parent) }))
    }

    private companion object {
        /** Who made every series here, and how many chapters each has. */
        const val AUTHOR = "Aki Ito"
        const val CHAPTERS = 40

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

/** One of the user's trackers, for what goes by the contract alone. */
fun contractTracker(id: Long): Tracker = object : Tracker {
    override val id = id
    override val site = siteOf(id)
    override val name = "$id"
    override val canBePrivate = false
    override val isLoggedIn = true
    override val login = 1
    override val logins = flowOf(1)
    override val account = ""
    override fun logOut() = Unit
}
