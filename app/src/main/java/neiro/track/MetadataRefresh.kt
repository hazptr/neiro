package neiro.track

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.source.interactor.GetIncognitoState
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.network.HttpException
import eu.kanade.tachiyomi.util.system.isOnline
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import logcat.LogPriority
import mihon.core.metro.AppCoroutineScope
import mihon.domain.source.interactor.UpdateMangaFromRemote
import neiro.data.db.NeiroDb
import neiro.data.db.NeiroTables
import neiro.library.HiddenSeries
import neiro.library.SeriesKey
import neiro.network.networkChanges
import neiro.series.SeriesSettings
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.MangaTracker
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.source.local.LocalSource
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Fetches the details of the library's series again that Track automatically would follow if their source had named a tracker
 * id, because the user said so. Only those of sources that gave one of use for another series, and that weren't asked
 * since the app keeps the ids ([SourceAsked]). [AutoTracking] tracks what it finds.
 */
@Inject
@SingleIn(AppScope::class)
class MetadataRefresh(
    private val context: Context,
    @AppCoroutineScope private val appScope: CoroutineScope,
    private val db: NeiroDb,
    private val sourceManager: SourceManager,
    private val sourcePreferences: SourcePreferences,
    private val trackerManager: TrackerManager,
    private val seriesSettings: SeriesSettings,
    private val incognito: GetIncognitoState,
    private val getManga: GetManga,
    private val said: TrackingAnswers,
    private val finder: TrackFinder,
    private val sourceAsked: SourceAsked,
    private val updateFromRemote: UpdateMangaFromRemote,
    private val autoTracking: AutoTracking,
    preferenceStore: PreferenceStore,
) {
    private val kept = Held(
        preferenceStore.getObjectFromString(
            key = Preference.appStateKey("neiro_metadata_refresh"),
            defaultValue = RefreshRun(),
            serializer = { Json.encodeToString(it) },
            deserializer = { Json.decodeFromString<RefreshRun>(it) },
        ),
    )

    /** The series whose source failed, the latest last: they are asked last the next time. */
    private val failed = Held(
        preferenceStore.getObjectFromString(
            key = Preference.appStateKey("neiro_metadata_refresh_failed"),
            defaultValue = emptyList(),
            serializer = { Json.encodeToString(it) },
            deserializer = { Json.decodeFromString<List<Long>>(it) },
        ),
    )

    /** Whether the user answered the line that recommends it. */
    private val isAnswered = preferenceStore.getBoolean(
        Preference.appStateKey("neiro_metadata_refresh_answered"),
        false,
    )

    // One that was replaced still finishes the series it's at
    private val running = Mutex()

    private var saved = TimeSource.Monotonic.markNow()

    init {
        // Its work may never have been asked for, or have broken off
        appScope.launch {
            if (!kept.get().isOver) MetadataRefreshWorker.goOn(context)
            forgetAnswered()
        }
    }

    /** How far it is, also while it waits for a connection; null when there is nothing to go on with. */
    val run: Flow<RefreshRun?> = flow { emitAll(kept.changes()) }
        .map { run -> run.takeUnless { it.isOver } }
        .flowOn(Dispatchers.IO)

    /** What to say of it: how far it is while it runs, and what came of it until [forget]. */
    val news: Flow<RefreshRun?> = flow {
        emitAll(
            combine(kept.changes(), MetadataRefreshWorker.isRunning(context).withoutGaps()) { run, isRunning ->
                run.takeIf { it.total > 0 && (it.isOver || isRunning) }
            },
        )
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    /** How many series there are to fetch. */
    val count: Flow<Int> = merge(
        db.followed("manga", "chapter", "manga_track"),
        db.changes(NeiroTables.SourceAsked),
        seriesSettings.changes(),
        said.trackedOn,
        said.matches,
        trackerManager.loggedInTrackersFlow(),
        HiddenSeries.locked,
        incognito.subscribe(null),
        sourcePreferences.incognitoExtensions.changes(),
        sourceManager.sources,
    ).conflate().transform {
        emit(series().values.sumOf { it.size })
        // A library update writes all the time
        delay(BETWEEN_COUNTS)
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    /** [count] as long as it is to be recommended, else 0: until the user answered, and with a connection. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val recommended: Flow<Int> = isAnswered.changes().flatMapLatest { isAnswered ->
        if (isAnswered) return@flatMapLatest flowOf(0)
        val isOnline = context.networkChanges().onStart { emit(Unit) }.map { context.isOnline() }
        combine(count, isOnline.distinctUntilChanged()) { count, isOnline -> if (isOnline) count else 0 }
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    /** Those that failed and were answered since, whoever asked, are of no more use. */
    private suspend fun forgetAnswered() {
        val answered = failed.get().filter {
            getManga.await(it)?.trackers?.isEmpty() != true || sourceAsked.isAsked(it)
        }
        synchronized(kept) { failed.set(failed.get() - answered.toSet()) }
    }

    /** The series to fetch, by their sources. */
    private suspend fun series(): Map<Long, List<Long>> {
        val on = said.trackedOn()
        val trackers = finder.own().filterValues { it.id in on }
        if (trackers.isEmpty()) return emptyMap()
        val unnamed = db.query(UNNAMED, LocalSource.ID) {
            val linked = getString(3)?.split(',')?.mapTo(HashSet()) { it.toLong() }.orEmpty()
            Unnamed(getLong(0)!!, SeriesKey(getLong(1)!!, getString(2)!!), linked, isPrivate = getLong(4) == 1L)
        }
        val sites = db.query(NAMED) { getLong(0) to getString(1)?.let(MangaTracker::fromKey) }
            .groupBy({ it.first }, { it.second })
        val useful = sites.mapValues { (_, named) -> trackers.ledToBy(named.filterNotNull().toSet()) }
        val open = unnamed.groupBy { it.key.source }
            .filterKeys { sourceManager.get(it) != null && !incognito.await(it) }.values.flatten()
        return HiddenSeries.awaitNotifiable(open) { it.id }
            .filter { finder.isOpen(it.key, useful[it.key.source].orEmpty(), it.linked, it.isPrivate) }
            .groupBy({ it.key.source }, { it.id })
    }

    /** Those that ids on the sites [named] lead to, by themselves or as MangaBaka may be asked by them. */
    private fun Map<MangaTracker, Tracker>.ledToBy(named: Set<MangaTracker>): Map<MangaTracker, Tracker> {
        val isAsked = finder.asksCatalog && named.any { it in MangaBakaCatalog.ASKED_BY }
        return filterKeys { it in named || (isAsked && it in MangaBakaCatalog.TRACKERS) }
    }

    /**
     * A series without an id of its source's, and the trackers it is [linked] to, by their ids. [isPrivate]: an entry
     * there is.
     */
    private class Unnamed(val id: Long, val key: SeriesKey, val linked: Set<Long>, val isPrivate: Boolean)

    /** The user wants the series fetched that are [count]ed now. */
    fun start() {
        isAnswered.set(true)
        appScope.launch {
            val series = series()
            synchronized(kept) {
                if (series.isEmpty() || !kept.get().isOver) return@launch
                val all = series.values.flatten().toSet()
                failed.set(failed.get().filter { it in all })
                val turns = failed.get().withIndex().associate { (turn, id) -> id to turn }
                kept.set(RefreshRun(all.size, series.mapValues { (_, ids) -> ids.sortedBy { turns[it] ?: -1 } }))
            }
            MetadataRefreshWorker.start(context)
        }
    }

    /** The user doesn't want it recommended any more. */
    fun notNow() = isAnswered.set(true)

    /** What isn't fetched yet stays [count]ed. */
    fun cancel() {
        synchronized(kept) { kept.set(RefreshRun()) }
        MetadataRefreshWorker.cancel(context)
    }

    /** What came of it was seen. */
    fun forget() = synchronized(kept) { if (kept.get().isOver) kept.set(RefreshRun()) }

    /** Fetches what is left: a series at a time from each source, from a few sources at once. */
    internal suspend fun run(longest: Duration = LONGEST, savedEvery: Duration = SAVED_EVERY): AutoTracking.Outcome =
        running.withLock {
            val end = TimeSource.Monotonic.markNow() + longest
            val slots = Semaphore(SOURCES)
            try {
                coroutineScope {
                    kept.get().left.entries.sortedByDescending { it.value.size }.forEach { (source, series) ->
                        launch { slots.withPermit { fetch(source, series, end, savedEvery) } }
                    }
                }
            } finally {
                synchronized(kept) { save() }
                withContext(NonCancellable) { autoTracking.lineUpNew() }
            }
            when {
                kept.get().isOver -> AutoTracking.Outcome.DONE
                context.isOnline() -> AutoTracking.Outcome.MORE
                else -> AutoTracking.Outcome.LATER
            }
        }

    private fun save() {
        kept.save()
        failed.save()
    }

    /** Fetches [series] of [source] until [end]. One that wants to be left alone is, with all that is left of it. */
    private suspend fun fetch(source: Long, series: List<Long>, end: TimeMark, savedEvery: Duration) {
        var failures = 0
        for ((at, id) in series.withIndex()) {
            if (end.hasPassedNow()) return
            val answer = ask(id)
            val hasFailed = answer == Answer.FAILED || answer == Answer.REFUSED
            // It goes on with this one
            if (hasFailed && !context.isOnline()) return
            failures = if (hasFailed) failures + 1 else 0
            val isLeftAlone = answer == Answer.REFUSED || failures == MOST_FAILURES
            settle(source, if (isLeftAlone) series.drop(at) else listOf(id), answer)
            if (saved.elapsedNow() > savedEvery) {
                saved = TimeSource.Monotonic.markNow()
                // One that is through with its id only here would be left out
                autoTracking.lineUpNew()
                synchronized(kept) { save() }
            }
            if (isLeftAlone) return
        }
    }

    private enum class Answer { FOUND, NONE, FAILED, REFUSED, NOT_ASKED }

    /** Has the details of the series [id] fetched, unless they were meanwhile or it isn't to be tracked any more. */
    private suspend fun ask(id: Long): Answer = try {
        val manga = getManga.await(id)
        val on = said.trackedOn()
        when {
            manga == null -> Answer.NOT_ASKED

            manga.trackers.isNotEmpty() -> {
                // The app may have been closed before that was in line
                autoTracking.onNewId(id)
                Answer.FOUND
            }

            sourceAsked.isAsked(id) -> Answer.NONE

            finder.open(manga).values.none { it.id in on } -> Answer.NOT_ASKED

            else -> {
                val fetched = updateFromRemote(manga, updateDetails = true)
                // Its details may be here though its chapters failed
                if (getManga.await(id)?.trackers.isNullOrEmpty()) {
                    val _ = fetched.getOrThrow()
                    Answer.NONE
                } else {
                    Answer.FOUND
                }
            }
        }
    } catch (e: Throwable) {
        // A cancelled one comes back as a failure, and extensions throw errors too
        currentCoroutineContext().ensureActive()
        logcat(LogPriority.WARN, e) { "Refresh metadata: no answer from the source" }
        if (e is HttpException && e.code == TOO_MANY_REQUESTS) Answer.REFUSED else Answer.FAILED
    }

    /**
     * [answer] is what came of the first of [series] of [source], and the others won't be asked. When nothing was found
     * there is nothing to say of it.
     */
    private fun settle(source: Long, series: List<Long>, answer: Answer) = synchronized(kept) {
        val now = kept.get()
        // Cancelled meanwhile
        if (now.isOver) return@synchronized
        val hasFailed = answer == Answer.FAILED || answer == Answer.REFUSED
        failed.hold(failed.get() - series.first() + listOfNotNull(series.first().takeIf { hasFailed }))
        val rest = now.left[source].orEmpty() - series.toSet()
        val next = now.copy(
            total = now.total - (series.size - 1),
            left = if (rest.isEmpty()) now.left - source else now.left + (source to rest),
            found = now.found + if (answer == Answer.FOUND) 1 else 0,
        )
        kept.hold(if (next.isOver && next.found == 0) RefreshRun() else next)
    }

    private companion object {
        /** As many as a library update has. */
        const val SOURCES = 5

        /** In a row, before a source is left alone. */
        const val MOST_FAILURES = 3
        const val TOO_MANY_REQUESTS = 429

        /** Android stops work after ten minutes. */
        val LONGEST = 8.minutes
        val SAVED_EVERY = 10.seconds
        val BETWEEN_COUNTS = 1.seconds

        /** The sites each source named an id on, for any series. */
        const val NAMED = """
            SELECT DISTINCT m.source_id, j.key FROM manga m JOIN json_each(m.remote_trackers) j
            WHERE m.remote_trackers != '{}'
        """

        /** Started series of the library, of sources that named an id for any series. */
        const val UNNAMED = """
            SELECT m.id, m.source_id, m.remote_url,
                (SELECT group_concat(t.tracker_id) FROM manga_track t WHERE t.manga_id = m.id),
                EXISTS (SELECT 1 FROM manga_track t WHERE t.manga_id = m.id AND t.private = 1)
            FROM manga m
            WHERE m.user_favorite_at IS NOT NULL AND m.source_id != ? AND m.remote_trackers = '{}'
            AND m.source_id IN (SELECT source_id FROM manga WHERE remote_trackers != '{}')
            AND NOT EXISTS (SELECT 1 FROM neiro_source_asked a WHERE a.manga_id = m.id)
            AND EXISTS (SELECT 1 FROM chapter c WHERE c.manga_id = m.id AND c.user_read = 1)
        """
    }
}

/**
 * How far [MetadataRefresh] is with [total] series: those [left] by their sources, and how many it [found] an id for.
 */
@Serializable
data class RefreshRun(val total: Int = 0, val left: Map<Long, List<Long>> = emptyMap(), val found: Int = 0) {
    val done: Int get() = total - left.values.sumOf { it.size }
    val isOver: Boolean get() = left.isEmpty()
}
