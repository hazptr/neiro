package neiro.home

import androidx.compose.runtime.Immutable
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.base.BasePreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.LocalDate
import logcat.LogPriority
import neiro.chapters.chapterNumber
import neiro.data.db.NeiroDb
import neiro.details.SeriesEditStore
import neiro.downloads.DownloadedOnly
import neiro.library.HiddenSeries
import neiro.library.SeriesKey
import neiro.live.PageByPage
import neiro.place.PlaceReader
import neiro.place.SeriesStand
import neiro.place.StandQueries
import neiro.place.goesOn
import neiro.place.isOver
import neiro.place.waitUntil
import neiro.preview.bannerSource
import neiro.preview.shownBanner
import neiro.series.SeriesSettings
import neiro.updates.NewChapters
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.interactor.GetMangaByUrlAndSourceId
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaCover
import tachiyomi.domain.manga.model.MangaStatus
import tachiyomi.domain.manga.model.asMangaCover
import tachiyomi.domain.updates.model.UpdatesWithRelations
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant
import kotlin.time.TimeSource

/** A series on Home and the chapter it goes on with, or the last one when it [isUpToDate]. */
@Immutable
data class HomeSeries(
    val mangaId: Long,
    val key: SeriesKey,
    val title: String,
    val cover: MangaCover,
    val chapterId: Long,
    val chapterNumber: Double,
    val chapterName: String,
    /** The page it was left on, when that is known; its picture only of a series read page by page. */
    val page: SavedPage?,
    /** The width of that picture by its height, known before it is loaded; null without one. */
    val pageShape: Float? = null,
    /** The wide picture its source has of it, or the user gave it. */
    val banner: String? = null,
    /** Whose client loads that. */
    val bannerSource: Long = cover.sourceId,
    /** Only downloaded chapters may be read and there is none to go on with. */
    val isMissing: Boolean = false,
    /** Its source sells the chapter, though the user may go on with it. */
    val isSold: Boolean = false,
    /** The number of the last chapter read, when it has one. */
    val lastNumber: Double? = null,
    /** How many chapters are left to read from here, as the series page lists them. */
    val left: Int = 0,
    /** What this one still takes, when that's known. */
    val minutes: Int? = null,
    /** How long ago it was last read, after a break. */
    val away: Away? = null,
    /** How many chapters came since it was last read. */
    val newCount: Int = 0,
    val isUpToDate: Boolean = false,
    /** The day the next chapter is expected of one that [isUpToDate]. */
    val expected: LocalDate? = null,
) {
    /** How much of the chapter is read, when that's known: only with the page left in this chapter. */
    val share: Double? get() = page?.takeIf { it.chapterId == chapterId }?.share?.takeIf { it > 0 && it < 1 }
}

/** A library series with [chapters], none of them read. */
@Immutable
data class NotStarted(val manga: Manga, val chapters: Int)

/** What Home shows. */
@Immutable
data class HomeContent(
    /**
     * What the user is in, the one read last first; after those what was only opened, and a few that are up to date and
     * get a chapter soon.
     */
    val reading: List<HomeSeries> = emptyList(),
    /** Not read for a while. This and [notStarted] are for [neiro.discover.TryNext]. */
    val stopped: List<HomeSeries> = emptyList(),
    /** Others each day. */
    val notStarted: List<NotStarted> = emptyList(),
    /** All of it is read. */
    val complete: Boolean = false,
)

/**
 * Home's series, read straight from the tables that decide them instead of the whole library, so it takes as long with
 * 1,500 series as with 15: what the user is in first, then what waits. Follows History, chapters, series, locks and
 * settings while Home is on screen; kept for the process, so Home is there at once each time it shows.
 */
@SingleIn(AppScope::class)
class HomeData internal constructor(
    private val db: NeiroDb,
    private val savedPages: SavedPages,
    private val getManga: suspend (Long) -> Manga?,
    private val stand: suspend (Manga, now: Instant) -> SeriesStand,
    private val isPaged: (Manga) -> Boolean,
    private val isHidden: (Manga) -> Boolean,
    private val hide: (SeriesKey, Boolean) -> Unit,
    private val hiddenSeries: suspend () -> List<Manga>,
    private val downloads: Flow<Unit>,
    private val adultSources: Flow<Set<Long>>,
    private val showAdult: Flow<Boolean>,
    private val keeping: Flow<Boolean>,
    /** Emits at once and when a setting that decides what is said of a series changes. */
    private val settings: Flow<Any>,
    /** What counts as new at New; null until known. */
    private val newChapters: Flow<List<UpdatesWithRelations>?>,
    /** The statuses the user gave, by series. */
    private val editedStatuses: suspend () -> Map<Long, MangaStatus>,
    private val pageShape: (SavedPage) -> Float? = PageImages::shapeOf,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val until: suspend (Instant) -> Unit = ::waitUntil,
) {

    @Inject
    constructor(
        db: NeiroDb,
        savedPages: SavedPages,
        getManga: GetManga,
        getMangaByKey: GetMangaByUrlAndSourceId,
        placeReader: PlaceReader,
        pageByPage: PageByPage,
        seriesSettings: SeriesSettings,
        downloadedOnly: DownloadedOnly,
        adultSources: AdultSources,
        preferences: HomePreferences,
        basePreferences: BasePreferences,
        newChapters: NewChapters,
        edits: SeriesEditStore,
    ) : this(
        db = db,
        savedPages = savedPages,
        getManga = getManga::await,
        stand = { manga, now -> placeReader.of(manga, now = now) },
        isPaged = pageByPage::isPaged,
        isHidden = { seriesSettings.get(SeriesKey.of(it), SeriesSettings.HOME_HIDDEN) != null },
        hide = { key, hidden -> seriesSettings.set(key, SeriesSettings.HOME_HIDDEN, if (hidden) "1" else null) },
        hiddenSeries = {
            seriesSettings.all().keys.filter { it.name == SeriesSettings.HOME_HIDDEN }
                .mapNotNull { getMangaByKey.await(it.key.url, it.key.source) }
        },
        downloads = downloadedOnly.changes,
        adultSources = adultSources.ids,
        showAdult = preferences.homeAdult.changes(),
        keeping = HomeReader.keeping,
        settings = combine(pageByPage.changes, basePreferences.downloadedOnly.changes(), ::Pair),
        newChapters = newChapters.chapters,
        editedStatuses = edits::statuses,
    )

    private val queries = StandQueries(db)
    private val scope = CoroutineScope(SupervisorJob())
    private val hiddenChanges = MutableStateFlow(0)
    private val rules = combine(HiddenSeries.hidden, adultSources, showAdult, hiddenChanges) { locked, adult, show, _ ->
        Rules(locked, adult, show)
    }

    /** Null until it is read the first time. */
    val content: StateFlow<HomeContent?> = follow()
        .flowOn(Dispatchers.IO)
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    /** The first series with new chapters of those not in [HomeContent.reading]. Null until both are known. */
    val alsoNew: StateFlow<List<NewSeries>?> = combine(content, newChapters, rules) { home, new, rules ->
        if (home?.complete != true || new == null) return@combine null
        try {
            alsoNew(new, home.reading.mapTo(HashSet()) { it.mangaId }, rules)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Home: reading what's new failed" }
            emptyList()
        }
    }
        .filterNotNull()
        .flowOn(Dispatchers.IO)
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    /** What Home goes on with, read now: [content] stands still while Home is away. Null when there is nothing. */
    suspend fun next(): HomeSeries? =
        follow().flowOn(Dispatchers.IO).first().reading.firstOrNull()?.takeUnless { it.isUpToDate }

    /** The series taken off Home, by title. Without those of locked views, which no list may name. */
    val hidden: Flow<List<Manga>> = combine(HiddenSeries.hidden, hiddenChanges) { locked, _ ->
        hiddenSeries().filterNot { it.id in locked }.sortedBy { it.title.lowercase() }
    }.flowOn(Dispatchers.IO)

    /** Takes the series [key] off Home, or puts it back. */
    fun setHidden(key: SeriesKey, hidden: Boolean) {
        hide(key, hidden)
        hiddenChanges.update { it + 1 }
    }

    /** What decides which series may show at all. */
    private data class Rules(val locked: Set<Long>, val adultSources: Set<Long>, val showAdult: Boolean)

    /** The series [mangaId]; null when Home may not show it. */
    private suspend fun visible(mangaId: Long, rules: Rules): Manga? {
        if (mangaId in rules.locked) return null
        return getManga(mangaId)
            ?.takeUnless(isHidden)
            ?.takeIf { rules.showAdult || !HomeChoice.isAdult(it, rules.adultSources) }
    }

    private suspend fun alsoNew(chapters: List<UpdatesWithRelations>, above: Set<Long>, rules: Rules): List<NewSeries> {
        val found = mutableListOf<List<UpdatesWithRelations>>()
        for ((mangaId, ofSeries) in chapters.groupBy { it.mangaId }) {
            if (found.size == NewSeries.MOST) break
            if (mangaId !in above && visible(mangaId, rules) != null) found += ofSeries
        }
        if (found.isEmpty()) return emptyList()
        val numbers = queries.numbers(found.flatten().map { it.chapterId })
        return found.map { NewSeries.of(it, numbers) }
    }

    private fun follow(): Flow<HomeContent> = channelFlow {
        val changed = Channel<Unit>(Channel.CONFLATED)
        var rules: Rules? = null
        launch {
            this@HomeData.rules.collect {
                rules = it
                changed.trySend(Unit)
            }
        }
        launch { downloads.collect { changed.trySend(Unit) } }
        launch { savedPages.changes.collect { changed.trySend(Unit) } }
        launch { settings.drop(1).collect { changed.trySend(Unit) } }
        val handle = db.onMihonChange("history", "chapter", "manga") { changed.trySend(Unit) }
        try {
            var last = content.value
            var restarts = 0
            var change: Job? = null
            for (event in changed) {
                val current = rules ?: continue
                // The reader was just left: its page is a moment away, and Home changes once
                val _ = withTimeoutOrNull(if (last == null) FIRST_WAIT else KEEPING_WAIT) { keeping.first { !it } }
                try {
                    val started = TimeSource.Monotonic.markNow()
                    val read = Reading(current)
                    val reading = read.reading { inSight -> if (last == null) send(HomeContent(inSight)) }
                    // Until what waits is read again, it stays, without what moved up
                    val moved = reading.mapTo(HashSet()) { it.mangaId }
                    suspend fun waits(id: Long) = id !in moved && read.shown(id) != null
                    val early = HomeContent(
                        reading = reading,
                        stopped = last?.stopped.orEmpty().filter { waits(it.mangaId) },
                        notStarted = last?.notStarted.orEmpty().filter { waits(it.manga.id) },
                        complete = last?.complete == true,
                    )
                    send(early)
                    val first = started.elapsedNow()
                    // Leaving the reader writes a few tables in a row: what the user is in follows each at once,
                    // the rest once it's quiet
                    if (restarts < MAX_RESTARTS && !changed.isEmpty) {
                        restarts++
                        continue
                    }
                    val full = read.waiting(reading)
                    send(full)
                    last = full
                    change?.cancel()
                    change = read.changesAt()?.let { at ->
                        launch {
                            until(at)
                            changed.trySend(Unit)
                        }
                    }
                    logcat { "Home: ${reading.size} series in $first, everything in ${started.elapsedNow()}" }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logcat(LogPriority.ERROR, e) { "Home: reading failed" }
                    if (last == null) send(HomeContent(complete = true))
                }
                // A library update writes chapters all the time
                if (restarts >= MAX_RESTARTS) delay(BUSY_PAUSE)
                restarts = if (changed.isEmpty) 0 else restarts + 1
            }
        } finally {
            handle.close()
        }
    }

    /** One read of Home by [rules]. */
    private inner class Reading(private val rules: Rules) {
        private val time = now()
        private val series = HashMap<Long, Manga?>()
        private val candidates = HashMap<Long, HomeCandidate?>()
        private lateinit var lastReads: Map<Long, Long>
        private lateinit var arrivals: Map<Long, StandQueries.Arrivals>
        private lateinit var statuses: Map<Long, MangaStatus>

        /** [visible], read once. */
        suspend fun shown(mangaId: Long): Manga? {
            if (mangaId !in series) series[mangaId] = visible(mangaId, rules)
            return series[mangaId]
        }

        /** [shown] with where the user is in it. */
        private suspend fun candidate(mangaId: Long): HomeCandidate? {
            if (mangaId in candidates) return candidates[mangaId]
            return shown(mangaId)?.let {
                HomeCandidate(it, lastReads[mangaId], stand(it, Instant.fromEpochMilliseconds(time)))
            }
                .also { candidates[mangaId] = it }
        }

        /** When something else is to be read, though nothing was written. */
        fun changesAt(): Instant? = (
            arrivals.values.mapNotNull { it.opens?.let(Instant::fromEpochMilliseconds) } +
                candidates.values.mapNotNull { it?.stand?.changesAt }
            ).minOrNull()

        /** What the user is in. [onInSight] gets the start of it, as much as a phone shows, while the rest is read. */
        suspend fun reading(onInSight: suspend (List<HomeSeries>) -> Unit): List<HomeSeries> {
            // By last read, newest first
            lastReads = db.query(
                "SELECT manga_id, MAX(read_at) FROM history WHERE read_at > 0 GROUP BY manga_id ORDER BY 2 DESC",
            ) { getLong(0)!! to getLong(1)!! }.toMap(LinkedHashMap())
            val stopped = time - HomeChoice.STOPPED.inWholeMilliseconds
            arrivals = queries.arrivals(readSince = HomeChoice.following(time), since = stopped, now = time)
            // The one read last is first whenever it goes on
            val last = lastReads.keys.take(LOOK).firstNotNullOfOrNull { candidate(it) }
            val found = mutableListOf<Pair<Long, HomeCandidate>>()
            // Outside the library only the last one: he may have looked into many
            val opened = listOfNotNull(last?.takeIf { it.isOpened }).toMutableList()
            val places = HomeChoice.ROW_MAX - 1
            // When each would count from, at the latest
            val latest = lastReads.mapValues { (id, at) -> maxOf(at, arrivals[id]?.last ?: 0) }.filterValues {
                it >
                    stopped
            }
            var isInSight = false
            for ((id, at) in latest.entries.sortedByDescending { it.value }.take(LOOK)) {
                if (!isInSight && last?.goesOn == true) {
                    // Nothing that is still to come goes before these
                    val sure = found.filter { it.first >= at }.sortedByDescending { it.first }.map { it.second }
                    if (sure.size >= IN_SIGHT) {
                        isInSight = true
                        onInSight(series(listOf(last) + sure))
                    }
                }
                if (found.size >= places && found.sortedByDescending { it.first }[places - 1].first >= at) break
                if (id == last?.manga?.id) continue
                val candidate = candidate(id) ?: continue
                HomeChoice.inSince(candidate, time)?.let { found += it to candidate }
                if (candidate.isOpened && candidate.manga.favorite) opened += candidate
            }
            val others = found.sortedByDescending { it.first }.map { it.second }.take(places)
            val goesOn = (listOfNotNull(last?.takeIf { it.goesOn }) + others + opened).take(HomeChoice.ROW_MAX)
            val shown = goesOn.ifEmpty { listOfNotNull(last?.takeIf { it.stand.isReadToEnd }) }
            return series(shown + caughtUp(minOf(HomeChoice.WAITING_MAX, HomeChoice.ROW_MAX - shown.size), shown))
        }

        private suspend fun statusOf(mangaId: Long, given: Long): MangaStatus {
            if (!::statuses.isInitialized) statuses = editedStatuses()
            return statuses[mangaId] ?: MangaStatus.fromCode(given.toInt())
        }

        /** Up to [most] series read to their end that get a chapter soon, the soonest first, without those [shown]. */
        private suspend fun caughtUp(most: Int, shown: List<HomeCandidate>): List<HomeCandidate> {
            if (most == 0) return emptyList()
            val soon = HomeChoice.soon(time)
            val ids = db.query(
                """
                SELECT id, state_chapter_next_update, remote_status FROM manga WHERE user_favorite_at IS NOT NULL
                AND state_chapter_next_update BETWEEN ? AND ?
                AND id IN (SELECT manga_id FROM history WHERE read_at > ?)
                """,
                soon.first,
                soon.last,
                time - HomeChoice.STOPPED.inWholeMilliseconds,
            ) { Triple(getLong(0)!!, getLong(1)!!, getLong(2)!!) }
                .filter { (id, _, status) -> statusOf(id, status).goesOn }
                .associate { (id, next, _) -> id to next } - shown.map { it.manga.id }.toSet()
            val found = mutableListOf<HomeCandidate>()
            for (id in ids.keys.sortedWith(compareBy({ ids[it] }, { -(lastReads[it] ?: 0) })).take(LOOK)) {
                if (found.size == most) break
                candidate(id)?.takeIf { HomeChoice.isWaiting(it, time, soon) }?.let { found += it }
            }
            return found
        }

        suspend fun waiting(reading: List<HomeSeries>): HomeContent =
            HomeContent(reading, stopped(reading.mapTo(HashSet()) { it.mangaId }), notStarted(), complete = true)

        private suspend fun stopped(used: Set<Long>): List<HomeSeries> {
            val library = db.query("SELECT id, remote_status FROM manga WHERE user_favorite_at IS NOT NULL") {
                getLong(0)!! to getLong(1)!!
            }.associate { (id, status) -> id to statusOf(id, status) }
            val stopped = time - HomeChoice.STOPPED.inWholeMilliseconds
            val ids = lastReads.filter { (id, at) -> at < stopped && id in library }.keys.toMutableList()
            if (ids.size < HomeChoice.ROW_MAX) {
                ids += queries.readElsewhere(LOOK)
            }
            val found = mutableListOf<HomeCandidate>()
            var looked = 0
            // Stable: by last read within each
            for (id in ids.sortedBy { library[it]?.isOver != true }) {
                if (found.size == HomeChoice.ROW_MAX || looked == LOOK) break
                if (id in used) continue
                val candidate = candidate(id) ?: continue
                looked++
                if (HomeChoice.isStopped(candidate, time)) found += candidate
            }
            return series(found)
        }

        private suspend fun notStarted(): List<NotStarted> {
            val library = db.query("SELECT id FROM manga WHERE user_favorite_at IS NOT NULL ORDER BY id") {
                getLong(0)!!
            }
            val today = HomeChoice.today()
            val found = mutableListOf<NotStarted>()
            // Counting the chapters of a large library takes long: only of as many series as it takes
            for (ids in (library - lastReads.keys).sortedBy { HomeChoice.turn(it, today) }.chunked(LOOK)) {
                val chapters = queries.unread(ids)
                for (id in ids) {
                    val count = chapters[id] ?: continue
                    shown(id)?.let { found += NotStarted(it, count) }
                    if (found.size == HomeChoice.ROW_MAX) return found
                }
            }
            return found
        }

        private suspend fun series(found: List<HomeCandidate>): List<HomeSeries> {
            val pages = savedPages.of(found.map { it.manga.id })
            return found.map { candidate ->
                val manga = candidate.manga
                val stand = candidate.stand
                val chapter = stand.chapter!!
                val isUpToDate = !candidate.goesOn && !candidate.isOpened
                val page = pages[manga.id]?.takeIf { it.isOf(chapter) }
                    ?.let { if (isPaged(manga)) it else it.copy(file = null) }
                val home = HomeSeries(
                    mangaId = manga.id,
                    key = SeriesKey.of(manga),
                    title = manga.title,
                    cover = manga.asMangaCover(),
                    chapterId = chapter.id,
                    chapterNumber = chapter.chapterNumber,
                    chapterName = chapter.name,
                    isMissing = !isUpToDate && stand.isMissing,
                    isSold = stand.isSold,
                    banner = manga.shownBanner,
                    bannerSource = manga.bannerSource,
                    page = page,
                    pageShape = page?.let(pageShape),
                    lastNumber = stand.lastNumber,
                    newCount = HomeChoice.news(candidate, time)?.count ?: 0,
                    isUpToDate = isUpToDate,
                    expected = stand.expected,
                )
                if (isUpToDate) return@map home
                val away = HomeChoice.away(candidate.lastRead, time)
                home.copy(
                    left = stand.left,
                    minutes = if (away == null) stand.minutes(home.share) else null,
                    away = away,
                )
            }
        }
    }

    private companion object {
        /** Series looked into for a list before giving up on filling it. */
        const val LOOK = 40

        /** Covers a phone shows beside the first. */
        const val IN_SIGHT = 5
        const val MAX_RESTARTS = 5
        val BUSY_PAUSE = 1_000.milliseconds
        val KEEPING_WAIT = 700.milliseconds

        /** The same with nothing on screen yet. */
        val FIRST_WAIT = 250.milliseconds
    }
}
