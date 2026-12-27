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
import neiro.library.SeriesKey
import neiro.network.FailedAnswers
import neiro.series.SeriesSettings
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.history.interactor.GetHistory
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaTracker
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
    preferenceStore: PreferenceStore,
) {
    private val found = preferenceStore.getObjectFromString(
        key = Preference.appStateKey("neiro_tracking_found"),
        defaultValue = emptyMap(),
        serializer = { Json.encodeToString(it) },
        deserializer = { Json.decodeFromString<Map<Long, Found>>(it) },
    )

    /** Until when no series is asked about on opening it. */
    private val pausedUntil = preferenceStore.getLong(Preference.appStateKey("neiro_tracking_paused"), 0)

    private val mutableChosen = MutableSharedFlow<StartTracking>(extraBufferCapacity = 1)

    /** What was set in a tray's menu. */
    val chosen: SharedFlow<StartTracking> = mutableChosen.asSharedFlow()

    /** The trackers there are to ask about for [manga], none when it isn't to be asked about at all. */
    private suspend fun missing(manga: Manga): Map<MangaTracker, Tracker> =
        if (auto.start.get() != StartTracking.ASK || finder.isIncognito(manga) || finder.isTracked(manga)) {
            emptyMap()
        } else {
            finder.missing(manga)
        }

    /** Whether there is anything to ask about the series [mangaId]. */
    suspend fun isOffered(mangaId: Long): Boolean = getManga.await(mangaId)?.let { missing(it) }.orEmpty().isNotEmpty()

    /** What to show of [found] for the series [mangaId]. */
    suspend fun offer(mangaId: Long, found: Found, by: AskedBy): AskOffer? {
        val manga = getManga.await(mangaId) ?: return null
        val chapters = getChapters.await(mangaId)
        return AskOffer(manga, ListEntry.placeOf(chapters).takeIf { chapters.any { it.read } }, found, by)
    }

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
     * The other trackers of [found] that are looked for by an entry picked on [trackerId]: all of them when that had
     * another one, else those without one. None unless trackers are matched.
     */
    fun others(found: Found, trackerId: Long): List<Long> {
        if (!finder.matchOthers.get()) return emptyList()
        val isOther = found.trackers.any { it.trackerId == trackerId && it.isThere }
        return found.trackers.filter { it.trackerId != trackerId && (isOther || !it.isThere) }.map { it.trackerId }
    }

    /** [before] with what the user picked, [entry] of the tracker [trackerId], and what [others] have for it. */
    suspend fun pick(
        manga: Manga,
        before: Found,
        trackerId: Long,
        entry: TrackSearch,
    ): Found = withContext(Dispatchers.IO) {
        val site = TrackFinder.trackerOf(trackerId)!!
        val id = TrackFinder.idOf(site, entry)
        val isOther = before.trackers.any { it.trackerId == trackerId && it.isThere }
        val wanted = others(before, trackerId)
            .mapNotNull { other -> finder.loggedIn(other)?.let { TrackFinder.trackerOf(other)!! to it } }
            .toMap()
        val ids = try {
            if (wanted.isEmpty()) emptyMap() else finder.idsBy(site, id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Tracking: no other ids" }
            emptyMap()
        }
        val picked = finder.loggedIn(trackerId)?.let { tracker ->
            answer(tracker) { Answer(tracker, FoundOn.State.THERE, id, entry, listed(tracker, entry)) }
                // The user has seen it
                .let { if (it.state == FoundOn.State.THERE) it else Answer(tracker, FoundOn.State.THERE, id, entry) }
        }
        val answers = (listOfNotNull(picked) + ask(wanted, ids)).associateBy { it.tracker.id }
        val shown = entry.takeIf { isOther || !before.hasAny }
        before.copy(
            title = shown?.title ?: before.title,
            people = shown?.let(::peopleOf) ?: before.people,
            cover = shown?.cover_url ?: before.cover,
            trackers = before.trackers.map { on ->
                // What the catalog doesn't know now isn't there any less
                answers[on.trackerId]?.toFoundOn()?.takeIf { isOther || it.isThere } ?: on
            },
        ).also { keep(manga, it) }
    }

    /** Whether a tray about the series [mangaId] comes up by itself as its page is opened, at [now]. */
    suspend fun comesUp(mangaId: Long, now: Instant): Boolean {
        val manga = getManga.await(mangaId) ?: return false
        if (now.toEpochMilliseconds() < pausedUntil.get()) return false
        if (seriesSettings.get(SeriesKey.of(manga), SeriesSettings.TRACKING_ASKED) != null) return false
        val lastRead = getHistory.await(mangaId).mapNotNull { it.readAt }.maxOrNull()
        return listOfNotNull(manga.favoriteAt, lastRead).any { now - it < RECENT }
    }

    /** A tray about [manga] was in sight long enough to count: it doesn't come up again by itself. */
    fun seen(manga: Manga, by: AskedBy, now: Instant) {
        if (by == AskedBy.HAND) return
        setAsked(manga, now)
        // Left alone from here on, unless it is tracked
        if (by == AskedBy.OPENING) pausedUntil.set((now + PAUSE).toEpochMilliseconds())
    }

    private fun setAsked(manga: Manga, now: Instant) =
        seriesSettings.set(SeriesKey.of(manga), SeriesSettings.TRACKING_ASKED, "${now.toEpochMilliseconds()}")

    /** Tracks [manga] on the trackers [on], and never on [not]. */
    fun track(manga: Manga, on: List<FoundOn>, not: List<FoundOn>, by: AskedBy, now: Instant) {
        setAsked(manga, now)
        finder.leaveOut(manga, not.mapTo(HashSet()) { it.trackerId })
        if (by == AskedBy.OPENING) pausedUntil.set(0)
        auto.track(manga.id, on.map { AutoTracking.Pick(it.trackerId, it.id, it.listed) })
    }

    /** Never asks about [manga] again, and never tracks it by itself. */
    fun skip(manga: Manga, by: AskedBy, now: Instant) {
        finder.skip(manga)
        if (by == AskedBy.OPENING) pausedUntil.set((now + PAUSE).toEpochMilliseconds())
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
    private class Answer(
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
            trackers.map { (site, tracker) ->
                async {
                    val none = Answer(tracker, FoundOn.State.NOT_FOUND)
                    val id = ids[site] ?: return@async none
                    answer(tracker) {
                        finder.entry(tracker, id)?.let {
                            Answer(tracker, FoundOn.State.THERE, id, it, listed(tracker, it))
                        } ?: none
                    }
                }
            }.awaitAll()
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

        /** How long there is no other tray on opening a series after one that was skipped or left. */
        val PAUSE = 7.days
        const val MOST_KEPT = 300
        val YEAR = Regex("""\d{4}""")
    }
}
