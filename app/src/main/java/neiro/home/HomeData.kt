package neiro.home

import androidx.compose.runtime.Immutable
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.manga.interactor.GetExcludedScanlators
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import logcat.LogPriority
import neiro.data.db.NeiroDb
import neiro.downloads.NotOnSource
import neiro.library.HiddenSeries
import neiro.live.PageByPage
import neiro.preview.shownBanner
import neiro.series.SeriesKey
import neiro.series.SeriesSettings
import neiro.uploads.ChapterCounts
import neiro.uploads.ChapterListCounts
import neiro.uploads.ChapterListFilter
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.service.getChapterSort
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.interactor.GetMangaByUrlAndSourceId
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaCover
import tachiyomi.domain.manga.model.asMangaCover
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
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
    /** The wide picture its source has of it. */
    val banner: String? = null,
    /** The number of the last chapter read, when it has one. */
    val lastNumber: Double? = null,
    /** A chapter came since it was last read. */
    val isNew: Boolean = false,
    val isUpToDate: Boolean = false,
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
    /** What the user is in, the one read last first. */
    val reading: List<HomeSeries> = emptyList(),
    /** Not read for a while. This and [notStarted] are for [neiro.discover.TryNext]. */
    val stopped: List<HomeSeries> = emptyList(),
    /** Others each day. */
    val notStarted: List<NotStarted> = emptyList(),
    /** All of it is read. */
    val complete: Boolean = false,
)

/** Finds where the user is in a series, from the chapters its page lists. */
@Inject
class PlaceReader(
    private val db: NeiroDb,
    private val savedPages: SavedPages,
    private val getChapters: GetChaptersByMangaId,
    private val getExcludedScanlators: GetExcludedScanlators,
) {
    /**
     * The place in [manga]. [open] is the chapter the reader has open, as it is now, with its mark: History and the
     * chapter's progress are written while the reader closes.
     */
    suspend fun of(manga: Manga, open: Pair<Chapter, ReadMark>? = null): Place {
        // A page is kept only of a chapter that was read in
        val kept = savedPages.of(listOf(manga.id))[manga.id]?.chapterId
        val marks = db.query(
            """
            SELECT chapter_id, read_at, read_duration FROM history
            WHERE manga_id = ? AND read_at > 0 ORDER BY read_at DESC LIMIT $MARKS
            """,
            manga.id,
        ) {
            val chapterId = getLong(0)!!
            ReadMark(chapterId, getLong(1)!!, getLong(2) ?: 0L, moved = chapterId == kept)
        }
        fun now(chapters: List<Chapter>) =
            if (open == null) chapters else chapters.map { if (it.id == open.first.id) open.first else it }

        val all = now(getChapters.await(manga.id))
        val listed = if (getExcludedScanlators.await(manga.id).isEmpty()) {
            all
        } else {
            now(getChapters.await(manga.id, applyScanlatorFilter = true))
        }
        val opened = if (open == null) {
            marks
        } else {
            val (same, others) = marks.partition { it.chapterId == open.first.id }
            val mark = open.second
            listOf(
                mark.copy(
                    duration = mark.duration + same.sumOf { it.duration },
                    moved = mark.moved || same.any { it.moved },
                ),
            ) + others
        }
        val counted = ChapterListCounts.counted(listed, emptySet(), NotOnSource.kept(manga))
        val settings = ChapterListFilter.Settings.of(manga)
        // The upload last read in, or the one picked for its chapter since
        val last = opened.firstOrNull()
        val picked = last?.let { ChapterListFilter.picked(counted, settings, it.chapterId) }
        val shown = ChapterListFilter.apply(counted, settings, keepId = picked?.id ?: last?.chapterId ?: -1L) { it }
            .sortedWith(getChapterSort(manga, sortDescending = false))
        if (last == null || picked == null || picked.id == last.chapterId) return Place.of(shown, all, opened)
        val isBegun = last.moved || all.any { it.id == last.chapterId && it.lastPageRead > 0 }
        return Place.of(shown, all, listOf(last.copy(chapterId = picked.id, moved = isBegun)) + opened.drop(1))
    }

    /** How many chapters [manga] has, as the library counts them. */
    suspend fun counts(manga: Manga): ChapterCounts {
        val listed = getChapters.await(manga.id, applyScanlatorFilter = true)
        val counted = ChapterListCounts.counted(listed, emptySet(), NotOnSource.kept(manga))
        return ChapterListFilter.counts(counted, ChapterListFilter.Settings.of(manga))
    }

    private companion object {
        const val MARKS = 40
    }
}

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
    private val place: suspend (Manga) -> Place,
    private val isPaged: (Manga) -> Boolean,
    private val isHidden: (Manga) -> Boolean,
    private val hide: (SeriesKey, Boolean) -> Unit,
    private val hiddenSeries: suspend () -> List<Manga>,
    private val adultSources: Flow<Set<Long>>,
    private val showAdult: Flow<Boolean>,
    private val keeping: Flow<Boolean>,
    private val readingMode: Flow<Int>,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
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
        adultSources: AdultSources,
        preferences: HomePreferences,
    ) : this(
        db = db,
        savedPages = savedPages,
        getManga = getManga::await,
        place = { placeReader.of(it) },
        isPaged = pageByPage::isPaged,
        isHidden = { seriesSettings.get(SeriesKey.of(it), SeriesSettings.HOME_HIDDEN) != null },
        hide = { key, hidden -> seriesSettings.set(key, SeriesSettings.HOME_HIDDEN, if (hidden) "1" else null) },
        hiddenSeries = {
            seriesSettings.all().keys.filter { it.name == SeriesSettings.HOME_HIDDEN }
                .mapNotNull { getMangaByKey.await(it.key.url, it.key.source) }
        },
        adultSources = adultSources.ids,
        showAdult = preferences.homeAdult.changes(),
        keeping = HomeReader.keeping,
        readingMode = pageByPage.changes,
    )

    private val hiddenChanges = MutableStateFlow(0)

    /** Null until it is read the first time. */
    val content: StateFlow<HomeContent?> = follow()
        .flowOn(Dispatchers.IO)
        .stateIn(CoroutineScope(SupervisorJob()), SharingStarted.WhileSubscribed(5_000), null)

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

    private fun follow(): Flow<HomeContent> = channelFlow {
        val changed = Channel<Unit>(Channel.CONFLATED)
        var rules: Rules? = null
        launch {
            combine(HiddenSeries.hidden, adultSources, showAdult, hiddenChanges) { locked, adult, show, _ ->
                Rules(locked, adult, show)
            }.collect {
                rules = it
                changed.trySend(Unit)
            }
        }
        launch { savedPages.changes.collect { changed.trySend(Unit) } }
        launch { readingMode.drop(1).collect { changed.trySend(Unit) } }
        val handle = db.onMihonChange("history", "chapter", "manga") { changed.trySend(Unit) }
        try {
            var last = content.value
            var restarts = 0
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
        private lateinit var lastReads: Map<Long, Long>

        /** The series [mangaId]; null when Home may not show it. */
        suspend fun shown(mangaId: Long): Manga? {
            if (mangaId in rules.locked) return null
            if (mangaId in series) return series[mangaId]
            val manga = getManga(mangaId)
                ?.takeUnless(isHidden)
                ?.takeIf { rules.showAdult || !HomeChoice.isAdult(it, rules.adultSources) }
            series[mangaId] = manga
            return manga
        }

        /** [shown] with the user's place in it. */
        private suspend fun candidate(mangaId: Long): HomeCandidate? =
            shown(mangaId)?.let { HomeCandidate(it, lastReads[mangaId], place(it)) }

        /** What the user is in. [onInSight] gets the start of it, as much as a phone shows, while the rest is read. */
        suspend fun reading(onInSight: suspend (List<HomeSeries>) -> Unit): List<HomeSeries> {
            // By last read, newest first
            lastReads = db.query(
                "SELECT manga_id, MAX(read_at) FROM history WHERE read_at > 0 GROUP BY manga_id ORDER BY 2 DESC",
            ) { getLong(0)!! to getLong(1)!! }.toMap(LinkedHashMap())
            val stopped = time - HomeChoice.STOPPED.inWholeMilliseconds
            val fetched = db.query(
                """
                SELECT c.manga_id, MAX(c.state_date_fetch) FROM chapter c JOIN manga m ON m.id = c.manga_id
                WHERE c.manga_id IN (SELECT manga_id FROM history WHERE read_at > ?)
                AND c.user_read = 0 AND c.state_date_fetch > ? AND c.state_date_fetch > m.user_favorite_at
                GROUP BY c.manga_id
                """,
                HomeChoice.following(time),
                stopped,
            ) { getLong(0)!! to getLong(1)!! }.toMap()
            // The one read last is first whenever it goes on
            val last = lastReads.keys.take(LOOK).firstNotNullOfOrNull { candidate(it) }
            val found = mutableListOf<Pair<Long, HomeCandidate>>()
            val places = HomeChoice.ROW_MAX - 1
            // When each would count from, at the latest
            val latest = lastReads.mapValues { (id, at) -> maxOf(at, fetched[id] ?: 0) }.filterValues { it > stopped }
            var isInSight = false
            for ((id, at) in latest.entries.sortedByDescending { it.value }.take(LOOK)) {
                if (!isInSight && last?.place?.next != null) {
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
            }
            val others = found.sortedByDescending { it.first }.map { it.second }.take(places)
            return when {
                last?.place?.next != null -> series(listOf(last) + others)
                others.isNotEmpty() -> series(others)
                else -> series(listOfNotNull(last?.takeIf { it.place.anchor != null }))
            }
        }

        suspend fun waiting(reading: List<HomeSeries>): HomeContent =
            HomeContent(reading, stopped(reading.mapTo(HashSet()) { it.mangaId }), notStarted(), complete = true)

        private suspend fun stopped(used: Set<Long>): List<HomeSeries> {
            val library = db.query("SELECT id, remote_status FROM manga WHERE user_favorite_at IS NOT NULL") {
                getLong(0)!! to getLong(1)
            }.toMap()
            val finished = HomeChoice.FINISHED.map { it.code.toLong() }
            val stopped = time - HomeChoice.STOPPED.inWholeMilliseconds
            val ids = lastReads.filter { (id, at) -> at < stopped && id in library }.keys.toMutableList()
            if (ids.size < HomeChoice.ROW_MAX) {
                // Read before they came here: migrated, or tracked in another app
                ids += db.query(
                    """
                    SELECT id FROM manga WHERE user_favorite_at IS NOT NULL
                    AND NOT EXISTS (SELECT 1 FROM history WHERE history.manga_id = manga.id)
                    AND EXISTS (SELECT 1 FROM chapter WHERE chapter.manga_id = manga.id AND chapter.user_read = 1)
                    LIMIT $LOOK
                    """,
                ) { getLong(0)!! }
            }
            val found = mutableListOf<HomeCandidate>()
            var looked = 0
            // Stable: by last read within each
            for (id in ids.sortedBy { library[it] !in finished }) {
                if (found.size == HomeChoice.ROW_MAX || looked == LOOK) break
                if (id in used) continue
                val candidate = candidate(id) ?: continue
                looked++
                if (HomeChoice.isStopped(candidate, time)) found += candidate
            }
            return series(found)
        }

        private suspend fun notStarted(): List<NotStarted> {
            val chapters = db.query(
                """
                SELECT m.id, COUNT(DISTINCT COALESCE(c.remote_number, 'id ' || c.id))
                FROM manga m JOIN chapter c ON c.manga_id = m.id WHERE m.user_favorite_at IS NOT NULL
                GROUP BY m.id HAVING MAX(c.user_read) = 0
                """,
            ) { getLong(0)!! to getLong(1)!!.toInt() }.toMap()
            val today = HomeChoice.today()
            val found = mutableListOf<NotStarted>()
            for (id in (chapters.keys - lastReads.keys).sortedBy { HomeChoice.turn(it, today) }) {
                if (found.size == HomeChoice.ROW_MAX) break
                shown(id)?.let { found += NotStarted(it, chapters.getValue(id)) }
            }
            return found
        }

        private suspend fun series(found: List<HomeCandidate>): List<HomeSeries> {
            val pages = savedPages.of(found.map { it.manga.id })
            return found.map { candidate ->
                val manga = candidate.manga
                // With nothing to go on with, the last one read
                val chapter = candidate.place.next ?: candidate.place.anchor!!
                HomeSeries(
                    mangaId = manga.id,
                    key = SeriesKey.of(manga),
                    title = manga.title,
                    cover = manga.asMangaCover(),
                    chapterId = chapter.id,
                    chapterNumber = chapter.chapterNumber,
                    chapterName = chapter.name,
                    banner = manga.shownBanner,
                    page = pages[manga.id]?.takeIf { it.isOf(chapter) }
                        ?.let { if (isPaged(manga)) it else it.copy(file = null) },
                    lastNumber = candidate.place.anchor?.takeIf { it.isRecognizedNumber }?.chapterNumber,
                    isNew = HomeChoice.newSince(candidate, time) != null,
                    isUpToDate = candidate.place.next == null,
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
