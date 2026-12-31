package neiro.discover

import androidx.compose.runtime.Immutable
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.extension.ExtensionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import logcat.LogPriority
import neiro.data.db.NeiroDb
import neiro.data.db.NeiroTables
import neiro.details.SeriesDetails
import neiro.details.SeriesEditStore
import neiro.home.AdultSources
import neiro.home.HomeChoice
import neiro.home.HomePreferences
import neiro.library.HiddenSeries
import neiro.library.SeriesKey
import neiro.names.SeriesName
import neiro.related.RelatedTitlesStore
import neiro.series.SeriesSettings
import neiro.track.SourceLink
import tachiyomi.core.common.util.system.logcat
import tachiyomi.data.Database
import tachiyomi.data.MangaTrackersColumnAdapter
import tachiyomi.data.StringListColumnAdapter
import tachiyomi.data.manga.MangaMapper
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.model.StubSource
import tachiyomi.domain.source.service.SourceManager
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** A series the user may like. */
@Immutable
data class Suggestion(
    /** It on each source whose list had it, the one to open first. */
    val entries: List<Manga>,
    /** The read series whose lists had it, the one read most first. */
    val reasons: List<Manga>,
) {
    val best: Manga get() = entries.first()
}

/** A series read lately, with how many of its [chapters] were. */
data class ReadSeries(val manga: Manga, val chapters: Int)

/** The [titles] a source lists as related to [read], in its order. */
data class RelatedList(val read: ReadSeries, val titles: List<Manga>)

/** What decides which series may take part. */
data class DiscoverGates(
    /** The series of every locked view, open or not: a suggestion would tell what is behind it. */
    val locked: Set<Long>,
    val adultSources: Set<Long>,
    val showAdult: Boolean,
) {
    fun allow(manga: Manga) = manga.id !in locked && allowAge(manga)

    fun allowAge(manga: Manga) = showAdult || !HomeChoice.isAdult(manga, adultSources)
}

/**
 * Suggestions from what is stored: the related titles ([RelatedTitlesStore]) of the series read lately, without those
 * the user has, read before or doesn't want. Sends nothing; [DiscoverFetch] fills the store.
 */
@SingleIn(AppScope::class)
class Discovery internal constructor(
    private val db: NeiroDb,
    database: Database,
    private val edits: SeriesEditStore,
    private val related: suspend (mangaId: Long) -> List<Manga>?,
    private val notInterested: NotInterested,
    private val gates: Flow<DiscoverGates>,
    /** Whether a source is installed, turned on and not always read incognito. */
    private val isUsable: suspend (sourceId: Long) -> Boolean,
    /** Whether the user took a series off Home. */
    private val isHidden: (Manga) -> Boolean,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    /** Between two reads, however often something changes. */
    private val pause: Duration = 2.seconds,
) {

    @Inject
    constructor(
        db: NeiroDb,
        database: Database,
        edits: SeriesEditStore,
        relatedTitles: RelatedTitlesStore,
        notInterested: NotInterested,
        adultSources: AdultSources,
        homePreferences: HomePreferences,
        sourcePreferences: SourcePreferences,
        sourceManager: SourceManager,
        extensionManager: ExtensionManager,
        seriesSettings: SeriesSettings,
    ) : this(
        db = db,
        database = database,
        edits = edits,
        related = { relatedTitles.stored(it) },
        notInterested = notInterested,
        gates = combine(HiddenSeries.locked, adultSources.ids, homePreferences.homeAdult.changes(), ::DiscoverGates),
        isUsable = { id ->
            sourceManager.getOrStub(id) !is StubSource &&
                "$id" !in sourcePreferences.disabledSources.get() &&
                extensionManager.getExtensionPackage(id) !in sourcePreferences.incognitoExtensions.get()
        },
        isHidden = { seriesSettings.get(SeriesKey.of(it), SeriesSettings.HOME_HIDDEN) != null },
    )

    private val mangaMapper = database.mangaQueries.getMangaById(0, MangaMapper::mapManga).mapper

    /** The best first; null until read the first time. Follows what it goes by while someone looks. */
    val suggestions: StateFlow<List<Suggestion>?> = follow()
        .flowOn(Dispatchers.IO)
        .stateIn(CoroutineScope(SupervisorJob()), SharingStarted.WhileSubscribed(5_000), null)

    private fun follow(): Flow<List<Suggestion>> = channelFlow {
        val changed = Channel<Unit>(Channel.CONFLATED)
        launch { gates.collect { changed.trySend(Unit) } }
        launch { notInterested.titles.collect { changed.trySend(Unit) } }
        launch { db.changes(NeiroTables.RelatedSection).collect { changed.trySend(Unit) } }
        val history = db.onMihonChange("history") { changed.trySend(Unit) }
        val written = Channel<Unit>(Channel.CONFLATED)
        val slowly = Channel<Unit>(Channel.CONFLATED)
        val series = db.onMihonChange("manga") {
            written.trySend(Unit)
            slowly.trySend(Unit)
        }
        launch {
            // A library update writes series all the time
            for (write in slowly) {
                changed.trySend(Unit)
                delay(SERIES_PAUSE)
            }
        }
        launch {
            // One added to the library or taken out counts at once
            var last = library()
            for (write in written) {
                val now = library()
                if (now != last) changed.trySend(Unit)
                last = now
            }
        }
        try {
            for (change in changed) {
                try {
                    send(read())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logcat(LogPriority.ERROR, e) { "Discover: reading failed" }
                    if (suggestions.value == null) send(emptyList())
                }
                delay(pause)
            }
        } finally {
            history.close()
            series.close()
        }
    }

    /** Something else once a series was added to the library or taken out; null when it can't be read. */
    private suspend fun library(): Pair<Long, Long?>? = try {
        db.queryOne("SELECT COUNT(user_favorite_at), MAX(user_favorite_at) FROM manga") { getLong(0)!! to getLong(1) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        logcat(LogPriority.ERROR, e) { "Discover: reading the library failed" }
        null
    }

    /**
     * The series read lately that may lead to suggestions, the one read last first; without [usable] also those whose
     * source can't be used.
     */
    suspend fun reading(usable: Boolean = true): List<ReadSeries> {
        val gates = gates.first()
        return db.query(
            // Uploads of a chapter count once; one without a number is its own
            """
            SELECT ${RelatedTitlesStore.MANGA_SELECT}, (
                SELECT COUNT(DISTINCT COALESCE(c.remote_number, 'id ' || c.id)) FROM chapter c
                WHERE c.manga_id = m.id AND c.user_read = 1
            ) AS chapters
            FROM (SELECT manga_id, MAX(read_at) AS last FROM history GROUP BY manga_id) h JOIN manga m ON m.id = h.manga_id
            WHERE h.last > ? AND chapters >= ${HomeChoice.STARTED} ORDER BY h.last DESC
            """,
            now() - RECENT.inWholeMilliseconds,
        ) { ReadSeries(mangaMapper(this), getLong(CHAPTERS_COLUMN)!!.toInt()) }
            .let { rows -> edits.shown(rows, { it.manga }) { row, manga -> row.copy(manga = manga) } }
            .filter { gates.allow(it.manga) && (!usable || isUsable(it.manga.source)) && !isHidden(it.manga) }
    }

    /** The suggestions as of now, the best first. */
    internal suspend fun read(): List<Suggestion> {
        val started = TimeSource.Monotonic.markNow()
        val gates = gates.first()
        val lists = telling(reading().mapNotNull { read -> related(read.manga.id)?.let { RelatedList(read, it) } })
        if (lists.isEmpty()) return emptyList()
        val out = known() + notInterested.keys()
        return rank(lists, out)
            // One entry says 18+: so is the series
            .filter { suggestion -> suggestion.entries.all(gates::allow) }
            .mapNotNull { suggestion ->
                val entries = suggestion.entries.filter { isUsable(it.source) }
                if (entries.isEmpty()) null else suggestion.copy(entries = entries)
            }
            .also { logcat { "Discover: ${it.size} from ${lists.size} lists in ${started.elapsedNow()}" } }
    }

    /** The names and tracker ids of the series in the library or read before, on any source. */
    private suspend fun known(): Set<String> = named() + tracked()

    private suspend fun named(): Set<String> {
        val edited = edits.edits()
        return db.query(
            """
            SELECT remote_title, remote_alt_titles, remote_trackers, id FROM manga m WHERE user_favorite_at IS NOT NULL
            OR EXISTS (SELECT 1 FROM history h WHERE h.manga_id = m.id)
            OR EXISTS (SELECT 1 FROM chapter c WHERE c.manga_id = m.id AND c.user_read = 1)
            """,
        ) {
            val given = SeriesDetails(getString(0)!!, altTitles = StringListColumnAdapter.decode(getString(1)!!))
            val trackers = MangaTrackersColumnAdapter.decode(getString(2)!!)
            val shown = edited[getLong(3)!!]?.on(given)
            listOfNotNull(given, shown).flatMap { SeriesName.keys(it.title, it.altTitles, trackers) }
        }.flatMapTo(HashSet()) { it }
    }

    /** What the user linked himself. */
    private suspend fun tracked(): List<String> = db.query("SELECT tracker_id, remote_id FROM manga_track") {
        SourceLink.trackerOf(getLong(0)!!)?.let { SeriesName.trackerKey(it, "${getLong(1)}") }
    }.filterNotNull()

    internal companion object {
        /** Series read within this lead to suggestions. */
        private val RECENT = 90.days
        private val SERIES_PAUSE = 30.seconds

        /** The column after [RelatedTitlesStore.MANGA_SELECT]. */
        private val CHAPTERS_COLUMN = RelatedTitlesStore.MANGA_SELECT.count { it == ',' } + 1

        /** Longer lists are a source's catalogue. */
        private const val LONGEST_LIST = 100

        /** Shorter lists may be the same for two series by chance. */
        private const val SHORTEST_COMPARED = 5
        private const val SAME_SHARE = 0.9

        /** Read chapters that say all there is to say. */
        private const val PLENTY = 30

        /** [lists] without a source's catalogue, and without the ones it gives whatever the series. */
        fun telling(lists: List<RelatedList>): List<RelatedList> = lists.filter { list ->
            val urls = list.titles.mapTo(HashSet()) { it.url }
            urls.size <= LONGEST_LIST && lists.none { other ->
                other !== list && other.read.manga.source == list.read.manga.source &&
                    urls.size >= SHORTEST_COMPARED && other.titles.count { it.url in urls } >= SAME_SHARE * urls.size
            }
        }

        /**
         * The titles of [lists] as series, without those with a key ([SeriesName.keys]) in [out] and spin-offs of the series read. The one that
         * the most read series lead to is first, one vote each. Among those with as many, the series read take turns,
         * the one read more first: else one long list is all there is.
         */
        fun rank(lists: List<RelatedList>, out: Set<String>): List<Suggestion> = lists
            .sortedByDescending { it.read.chapters }
            .flatMap { list ->
                list.titles.filterNot { SeriesName.isNamedAfter(it.title, list.read.manga.title) }
                    .map { list.read to it }
            }
            .let { votes -> SeriesName.groupSame(votes) { (_, title) -> SeriesName.keys(title) } }
            .filterNot { votes -> votes.any { (_, title) -> SeriesName.keys(title).any(out::contains) } }
            .map { votes ->
                // A series read on two sources has one vote
                val reasons = SeriesName.groupSame(
                    votes.map {
                        it.first
                    },
                ) { SeriesName.keys(it.manga) }.map { it.first() }
                val entries = votes.map { it.second }.distinctBy { it.id }
                Suggestion(entries, reasons.map { it.manga }) to reasons.sumOf { it.chapters.coerceAtMost(PLENTY) }
            }
            // Stable: else in the order of the lists
            .sortedWith(
                compareByDescending<Pair<Suggestion, Int>> {
                    it.first.reasons.size
                }.thenByDescending { it.second },
            )
            .map { it.first }
            .let { ranked ->
                val turns = HashMap<Pair<Int, Long>, Int>()
                ranked.map { it to turns.merge(it.reasons.size to it.reasons.first().id, 1, Int::plus)!! }
            }
            .sortedWith(compareByDescending<Pair<Suggestion, Int>> { it.first.reasons.size }.thenBy { it.second })
            .map { it.first }
    }
}
