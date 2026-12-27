package neiro.track

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.track.model.toDomainTrack
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.data.track.model.TrackSearch
import eu.kanade.tachiyomi.network.HttpException
import eu.kanade.tachiyomi.util.system.isOnline
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import logcat.LogPriority
import mihon.core.metro.AppCoroutineScope
import neiro.library.SeriesKey
import neiro.network.FailedAnswers
import neiro.series.SeriesSettings
import neiro.series.SeriesSettingsImport
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.history.interactor.GetHistory
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaTracker
import java.io.IOException
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** What brought a tray about tracking up. */
enum class AskedBy { ADDING, OPENING, HAND }

/**
 * Asks the user whether a series is to be tracked, with [StartTracking.ASK]: what is found for it ([TrackFinder]), when
 * that is shown, and what comes of the answer. Nothing is written to a tracker before [track].
 */
@Inject
@SingleIn(AppScope::class)
class AskTracking(
    private val context: Context,
    private val getManga: GetManga,
    private val getHistory: GetHistory,
    private val getChapters: GetChaptersByMangaId,
    private val seriesSettings: SeriesSettings,
    private val finder: TrackFinder,
    private val auto: AutoTracking,
    @AppCoroutineScope private val appScope: CoroutineScope,
    preferenceStore: PreferenceStore,
) {
    private val found = preferenceStore.getObjectFromString(
        key = Preference.appStateKey("neiro_tracking_found"),
        defaultValue = emptyMap(),
        serializer = { Json.encodeToString(it) },
        deserializer = { Json.decodeFromString<Map<Long, Found>>(it) },
    )

    /** Until when no series is asked about on opening it, by the tracker's id. */
    private val pauses = preferenceStore.getObjectFromString(
        key = Preference.appStateKey("neiro_tracking_pauses"),
        defaultValue = emptyMap(),
        serializer = { Json.encodeToString(it) },
        deserializer = { Json.decodeFromString<Map<Long, Instant>>(it) },
    )

    private val mutableChosen = MutableSharedFlow<StartTracking>(extraBufferCapacity = 1)

    /** What was set in a tray's menu. */
    val chosen: SharedFlow<StartTracking> = mutableChosen.asSharedFlow()

    /**
     * The trackers there are to ask about for [manga], none when it isn't to be asked about at all. One that is tracked
     * already is only asked about once for each.
     */
    private suspend fun missing(manga: Manga): Map<MangaTracker, Tracker> {
        if (auto.start.get() != StartTracking.ASK || finder.isIncognito(manga)) return emptyMap()
        val missing = finder.missing(manga)
        if (missing.isEmpty() || !finder.isTracked(manga)) return missing
        val asked = asked(manga)
        return missing.filterValues { "${it.id}" !in asked }
    }

    /** Whether there is anything to ask about the series [mangaId]. */
    suspend fun isOffered(mangaId: Long): Boolean = getManga.await(mangaId)?.let { missing(it) }.orEmpty().isNotEmpty()

    /** Whether the page of the series [mangaId] has a way to its search: it is on no tracker, and won't be by itself. */
    suspend fun isTrackable(mangaId: Long): Boolean {
        val manga = getManga.await(mangaId) ?: return false
        val start = auto.start.get()
        if (start == StartTracking.OFF || finder.isIncognito(manga) || finder.isTracked(manga)) return false
        if (finder.open(manga).isEmpty()) return false
        return start == StartTracking.ASK || "$mangaId" in auto.failed.get() || finder.missing(manga).isEmpty()
    }

    /** What to show of [found] for the series [mangaId]. */
    suspend fun offer(mangaId: Long, found: Found, by: AskedBy): AskOffer? {
        val manga = getManga.await(mangaId) ?: return null
        return AskOffer(manga, placeIn(mangaId), found, by)
    }

    private suspend fun placeIn(mangaId: Long): Double? {
        val chapters = getChapters.await(mangaId)
        return ListEntry.placeOf(chapters).takeIf { chapters.any { it.read } }
    }

    /** The search for the series [mangaId], in [scope]; null without a tracker to search. */
    suspend fun search(mangaId: Long, start: SearchStart, scope: CoroutineScope): EntrySearch? {
        val manga = getManga.await(mangaId) ?: return null
        val sides = if (start.isChange) {
            listOfNotNull(start.trackerId?.let(finder::loggedIn)?.let { EntrySearch.Side(it) })
        } else {
            finder.unlinked(manga).values.map { EntrySearch.Side(it) }
        }
        val first = sides.find { it.tracker.id == start.trackerId }
            ?: sides.find { finder.matchOthers.get() && it.site in MangaBakaCatalog.TRACKERS }
            ?: sides.firstOrNull()
            ?: return null
        return EntrySearch(manga, placeIn(mangaId), sides, first, start, this, scope, appScope)
    }

    val matchesOthers: Boolean get() = finder.matchOthers.get()

    /** The tracker with [id], while the user is logged in to it. */
    fun tracker(id: Long): Tracker? = finder.loggedIn(id)

    fun nameOf(trackerId: Long): String = finder.nameOf(trackerId)

    /** What was found for the series [mangaId] before, whenever that was; null when there is nothing to offer. */
    suspend fun known(mangaId: Long): Found? {
        val manga = getManga.await(mangaId) ?: return null
        val missing = missing(manga)
        return kept(manga, missing)?.takeIf { missing.isNotEmpty() && it.hasAny }
    }

    /** What the trackers have for the series [mangaId], null when it is nothing or can't be said now. */
    suspend fun find(mangaId: Long): Found? = withContext(Dispatchers.IO) {
        val manga = getManga.await(mangaId) ?: return@withContext null
        val missing = missing(manga)
        if (missing.isEmpty()) return@withContext null
        val kept = kept(manga, missing)?.takeIf { Clock.System.now() - it.at < TrackFinder.FRESH }
        if (kept != null) return@withContext kept.takeIf { it.hasAny }
        if (!context.isOnline()) return@withContext null
        try {
            val ids = finder.ids(manga, missing.keys)
            ask(missing, ids).toFound(manga, missing).also { keep(manga, it) }.takeIf { it.hasAny }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Tracking: nothing found out" }
            null
        }
    }

    /**
     * Whether a tray about the series [mangaId] comes up by itself as its page is opened, at [now]: when it was [found]
     * on a tracker it wasn't asked about yet.
     */
    suspend fun comesUp(mangaId: Long, found: Found, now: Instant): Boolean {
        val manga = getManga.await(mangaId) ?: return false
        val asked = asked(manga)
        val paused = pauses.get().filterValues { now < it }.keys
        val isNew = found.trackers.any { it.isThere && "${it.trackerId}" !in asked && it.trackerId !in paused }
        if (!isNew) return false
        val lastRead = getHistory.await(mangaId).mapNotNull { it.readAt }.maxOrNull()
        return listOfNotNull(manga.favoriteAt, lastRead).any { now - it < RECENT }
    }

    /** A tray about [manga] was in sight long enough to count: only a tracker logged in to later brings it up again. */
    fun seen(manga: Manga, by: AskedBy, now: Instant) {
        if (by == AskedBy.HAND) return
        setAsked(manga)
        // Left alone from here on, unless it is tracked
        if (by == AskedBy.OPENING) pause(now)
    }

    /** The trackers the user was logged in to when asked about [manga], by their ids. */
    private fun asked(manga: Manga): Set<String> =
        seriesSettings.get(SeriesKey.of(manga), SeriesSettings.TRACKING_ASKED)
            ?.let(SeriesSettingsImport::decodeSet)
            .orEmpty()

    private fun setAsked(manga: Manga) = seriesSettings.set(
        SeriesKey.of(manga),
        SeriesSettings.TRACKING_ASKED,
        SeriesSettingsImport.encodeSet(asked(manga) + finder.loggedIn().map { "$it" }),
    )

    private fun pause(now: Instant) = pauses.set(finder.loggedIn().associateWith { now + PAUSE })

    /** Tracks [manga] as [picks] say, and never on the trackers [not]. */
    fun track(manga: Manga, picks: List<AutoTracking.Pick>, not: Set<Long>, by: AskedBy) {
        setAsked(manga)
        finder.leaveOut(manga, not)
        if (by == AskedBy.OPENING) pauses.set(emptyMap())
        auto.track(manga.id, picks)
    }

    /** Never asks about [manga] again nor tracks it by itself, on the trackers the user is logged in to now. */
    fun skip(manga: Manga, by: AskedBy, now: Instant) {
        finder.leaveOut(manga, finder.loggedIn())
        if (by == AskedBy.OPENING) pause(now)
    }

    /** Sets [start] from a tray's menu, which is said where it was open. */
    fun choose(start: StartTracking) {
        auto.start.set(start)
        val _ = mutableChosen.tryEmit(start)
    }

    private fun kept(manga: Manga, missing: Map<MangaTracker, Tracker>): Found? =
        found.get()[manga.id]?.takeIf { it.about == aboutOf(manga, missing.values) }

    internal fun keep(manga: Manga, now: Found) {
        // One without an answer is asked again
        if (!now.hasAny && now.trackers.any { it.state == FoundOn.State.NO_ANSWER }) return
        synchronized(found) {
            val all = found.get() + (manga.id to now)
            found.set(all.entries.sortedByDescending { it.value.at }.take(MOST_KEPT).associate { it.toPair() })
        }
    }

    /** The ids the source names for [manga] and which [trackers] are asked: with others they are asked again. */
    internal fun aboutOf(manga: Manga, trackers: Collection<Tracker>): Int =
        listOf(manga.trackers.mapKeys { it.key.key }, trackers.map { it.id }.sorted()).hashCode()

    /** What [tracker] said: its [entry] with [id], and that on the user's list. */
    internal class Answer(
        val tracker: Tracker,
        val state: FoundOn.State,
        val id: String = "",
        val entry: TrackSearch? = null,
        val listed: Listed? = null,
    ) {
        fun toFoundOn() = FoundOn(tracker.id, state, id, listed)
    }

    private suspend fun ask(trackers: Map<MangaTracker, Tracker>, ids: Map<MangaTracker, String>): List<Answer> =
        coroutineScope {
            trackers.map { (site, tracker) -> async { lookUp(tracker) { ids[site] } } }.awaitAll()
        }

    /** What [trackers] have for the entry with [id] on [site]. */
    internal suspend fun matching(site: MangaTracker, id: String, trackers: List<Tracker>): List<FoundOn> =
        coroutineScope {
            val ids = async {
                try {
                    finder.idsBy(site, id)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logcat(LogPriority.WARN, e) { "Tracking: no other ids" }
                    null
                }
            }
            val found = trackers.map { tracker ->
                async {
                    lookUp(tracker) {
                        (ids.await() ?: throw IOException("No ids"))[TrackFinder.trackerOf(tracker.id)!!]
                    }
                }
            }.awaitAll()
            ids.cancel()
            found.map { it.toFoundOn() }
        }

    /** The entry of [manga] on [tracker], the one with [id] or that known to be it ([TrackFinder.idOn]). */
    internal suspend fun entryOf(manga: Manga, tracker: Tracker, id: String?): Answer =
        lookUp(tracker) { id ?: finder.idOn(TrackFinder.trackerOf(tracker.id)!!, manga) }

    /** How the entry with [id], [entry], is on the user's list; null when it isn't or [tracker] doesn't say. */
    internal suspend fun listedAs(tracker: Tracker, id: String, entry: TrackSearch): Listed? =
        answer(tracker) { Answer(tracker, FoundOn.State.THERE, id, entry, listed(tracker, entry)) }.listed

    private suspend fun lookUp(tracker: Tracker, idOf: suspend () -> String?): Answer = answer(tracker) {
        val id = idOf()
        val entry = id?.let { finder.entry(tracker, it) } ?: return@answer Answer(tracker, FoundOn.State.NOT_FOUND)
        Answer(tracker, FoundOn.State.THERE, id, entry, listed(tracker, entry))
    }

    /** What [ask] gives, unless [tracker] fails or takes too long. */
    private suspend fun answer(tracker: Tracker, ask: suspend () -> Answer): Answer = try {
        withContext(FailedAnswers.throwing) { withTimeoutOrNull(PATIENCE) { ask() } }
            ?: Answer(tracker, FoundOn.State.NO_ANSWER)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        // Mihon's trackers throw errors too, for a status they don't know
        logcat(LogPriority.WARN, e) { "${tracker.name}: no answer about a series" }
        val isGone = e is HttpException && e.code == NOT_FOUND
        Answer(tracker, if (isGone) FoundOn.State.NOT_FOUND else FoundOn.State.NO_ANSWER)
    }

    private suspend fun listed(tracker: Tracker, entry: TrackSearch): Listed? = tracker.listed(entry)?.let {
        // A list's own entry comes without what it is of
        val track = TrackSearch.create(tracker.id).apply {
            title = entry.title
            tracking_url = entry.tracking_url
            copyPersonalFrom(it)
        }.toDomainTrack(idRequired = false)!!
        Listed(
            status = track.status,
            place = track.lastChapterRead,
            score = tracker.displayScore(track).takeIf { track.score > 0 },
        )
    }

    private fun List<Answer>.toFound(manga: Manga, missing: Map<MangaTracker, Tracker>): Found {
        val entries = mapNotNull { it.entry }
        val first = entries.firstOrNull()
        return Found(
            at = Clock.System.now(),
            about = aboutOf(manga, missing.values),
            title = first?.title.orEmpty(),
            people = first?.let(::peopleOf).orEmpty(),
            cover = entries.firstNotNullOfOrNull { entry -> entry.cover_url.ifEmpty { null } }.orEmpty(),
            trackers = map { it.toFoundOn() },
        )
    }

    private fun peopleOf(entry: TrackSearch): List<String> =
        listOfNotNull(entry.authors.firstOrNull(), YEAR.find(entry.start_date)?.value)

    private companion object {
        const val NOT_FOUND = 404

        /** How long a tracker is waited for. */
        val PATIENCE = 4.seconds

        /** A series added or read since then is one the user is busy with. */
        val RECENT = 30.days

        /** How long there is no other tray for the same trackers on opening a series after one was skipped or left. */
        val PAUSE = 7.days
        const val MOST_KEPT = 300
        val YEAR = Regex("""\d{4}""")
    }
}
