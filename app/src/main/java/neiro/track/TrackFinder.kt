package neiro.track

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.source.interactor.GetIncognitoState
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.data.track.model.TrackSearch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import neiro.library.HiddenSeries
import neiro.library.SeriesKey
import neiro.series.SeriesSettings
import neiro.series.SeriesSettingsImport
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.domain.manga.interactor.GetLibraryManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaTracker
import tachiyomi.domain.track.model.Track
import tachiyomi.domain.track.repository.TrackRepository
import tachiyomi.source.local.isLocal
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant
import eu.kanade.tachiyomi.data.database.models.Track as DbTrack

/**
 * Finds the entries of a series on the trackers the user is logged in to, from the ids the series' source
 * names. The source's id for a tracker is the entry there; MangaBaka, if it may be asked, has those of the others by
 * any of the source's, as long as it says nothing else than the source.
 */
@Inject
@SingleIn(AppScope::class)
class TrackFinder(
    private val tracks: TrackRepository,
    private val trackerManager: TrackerManager,
    private val seriesSettings: SeriesSettings,
    private val incognito: GetIncognitoState,
    private val sourcePreferences: SourcePreferences,
    private val catalog: MangaBakaCatalog,
    private val said: TrackingAnswers,
    private val getLibrary: GetLibraryManga,
    preferenceStore: PreferenceStore,
) {
    /** Whether the catalog may be asked. */
    val asksCatalog: Boolean get() = said.matchesWithMangaBaka()

    /** How long the catalog wants to be left alone. */
    val catalogRestsFor: Duration get() = catalog.restsFor

    /** What the catalog said, by series id. */
    private val answers = Held(
        preferenceStore.getObjectFromString(
            key = Preference.appStateKey("neiro_auto_tracking_answers"),
            defaultValue = emptyMap(),
            serializer = { Json.encodeToString(it) },
            deserializer = { Json.decodeFromString<Map<Long, Answer>>(it) },
        ),
    )

    /** The trackers series have to be put on, in their order in the settings. */
    fun own(): Map<MangaTracker, Tracker> =
        trackerManager.loggedInTrackers().mapNotNull { tracker -> trackerOf(tracker.id)?.let { it to tracker } }.toMap()

    /** The trackers [manga] isn't on. */
    suspend fun unlinked(manga: Manga): Map<MangaTracker, Tracker> = own().without(tracks.getTracksByMangaId(manga.id))

    private fun Map<MangaTracker, Tracker>.without(links: List<Track>): Map<MangaTracker, Tracker> {
        val taken = links.mapTo(HashSet()) { it.trackerId }
        return filterValues { it.id !in taken }
    }

    /** Whether nothing is looked up for [manga] by itself. */
    suspend fun isQuiet(manga: Manga): Boolean = !asksCatalog || isHidden(manga)

    /** Whether [manga] is Local, locked or in incognito: lists are often public. */
    suspend fun isHidden(manga: Manga): Boolean =
        manga.isLocal() || shown(listOf(manga), { it.id }, { it.source }).isEmpty()

    /** Emits at once and whenever [shown] may leave out others. */
    val hides: Flow<Unit> get() = combine(
        HiddenSeries.locked,
        incognito.subscribe(null),
        sourcePreferences.incognitoExtensions.changes(),
    ) { _, _, _ -> }

    /** Those of [items] whose series, by its id and source, is neither locked nor in incognito. */
    suspend fun <T> shown(items: List<T>, mangaId: (T) -> Long, sourceId: (T) -> Long): List<T> {
        val isIncognito = HashMap<Long, Boolean>()
        return HiddenSeries.awaitNotifiable(items, mangaId)
            .filterNot { item -> sourceId(item).let { isIncognito.getOrPut(it) { incognito.await(it) } } }
    }

    /**
     * Those of [unlinked] that [manga] may be put on right now, which all that isn't said on its own page goes by: none
     * while it is locked or in incognito, and with [isPrivate] or where it is to be so only those that can. Nor where the
     * user left it out, unless he says so [again][isAgain].
     */
    suspend fun open(manga: Manga, isAgain: Boolean = false, isPrivate: Boolean = false): Map<MangaTracker, Tracker> {
        if (!manga.favorite || isHidden(manga)) return emptyMap()
        val links = tracks.getTracksByMangaId(manga.id)
        val leftOut = LeftOut(leftOut(SeriesKey.of(manga)), isPrivate || links.any { it.private })
        return own().without(links).filterValues { tracker ->
            if (isAgain) !leftOut.isPrivate || tracker.supportsPrivateTracking else tracker !in leftOut
        }
    }

    /** Whether the series [key], which isn't on any of [trackers], may be put on one. */
    fun isOpen(key: SeriesKey, trackers: Map<MangaTracker, Tracker>): Boolean =
        trackers.openTo(key, isPrivate = false).isNotEmpty()

    /** What is added by itself to a private entry has to be private too. */
    private fun Map<MangaTracker, Tracker>.openTo(key: SeriesKey, isPrivate: Boolean): Map<MangaTracker, Tracker> =
        notLeftOut(key).filterValues { !isPrivate || it.supportsPrivateTracking }

    private fun Map<MangaTracker, Tracker>.notLeftOut(key: SeriesKey): Map<MangaTracker, Tracker> {
        val leftOut = LeftOut(leftOut(key))
        return filterValues { it !in leftOut }
    }

    /** What keeps a series off trackers: those [named] in [SeriesSettings.TRACKERS_UNLINKED], and a private entry. */
    class LeftOut(private val named: Set<String> = emptySet(), private val hasPrivateEntry: Boolean = false) {
        constructor(stored: String?, hasPrivateEntry: Boolean = false) :
            this(stored?.let(SeriesSettingsImport::decodeSet).orEmpty(), hasPrivateEntry)

        /** What it is put on has to be private. */
        val isPrivate: Boolean get() = hasPrivateEntry || PUBLIC in named

        operator fun contains(tracker: Tracker): Boolean = EVERYWHERE in named || "${tracker.id}" in named ||
            (isPrivate && !tracker.supportsPrivateTracking)
    }

    /**
     * The trackers [manga] is to be put on now, those it has or can get an id for: the ones the library is tracked on,
     * or [isByHand], as the user said so for this series, all. Then an entry he linked counts like an id of the source.
     * What the catalog adds to one with a private entry has to be private too.
     */
    suspend fun missing(manga: Manga, isByHand: Boolean = false): Map<MangaTracker, Tracker> {
        if (isByHand) return reachable(manga, wanted(manga), isByHand = true)
        val trackedOn = said.trackedOn()
        if (trackedOn.isEmpty()) return emptyMap()
        return reachable(manga, open(manga).filterValues { it.id in trackedOn })
    }

    /** Those of [unlinked] that the user didn't leave [manga] out of. */
    suspend fun wanted(manga: Manga): Map<MangaTracker, Tracker> = unlinked(manga).notLeftOut(SeriesKey.of(manga))

    /** The trackers [manga] isn't on yet, may be put on and has or can get an id for, whichever the library is tracked on. */
    suspend fun ready(manga: Manga): Map<MangaTracker, Tracker> = reachable(manga, open(manga))

    /** The trackers the ids of [manga] lead to though the user took it off or skipped it: none in incognito. */
    suspend fun readyAgain(manga: Manga): Map<MangaTracker, Tracker> =
        reachable(manga, open(manga, isAgain = true), isByHand = true)

    /** Those of [readyAgain] that the user left [manga] out of. */
    suspend fun leftOutOf(manga: Manga): Map<MangaTracker, Tracker> {
        val leftOut = LeftOut(leftOut(SeriesKey.of(manga)))
        return readyAgain(manga).filterValues { it in leftOut }
    }

    /** Whether MangaBaka has what there is to know of [manga] by an id its source names, and needn't be asked by title. */
    fun isKnownById(manga: Manga): Boolean = asksCatalog && named(manga).keys.any { it in MangaBakaCatalog.ASKED_BY }

    /** The trackers the ids of [manga] lead to, also where the user took it off before. */
    suspend fun byIds(manga: Manga): List<Tracker> = reachable(manga, unlinked(manga), isByHand = true).values.toList()

    private suspend fun reachable(
        manga: Manga,
        trackers: Map<MangaTracker, Tracker>,
        isByHand: Boolean = false,
    ): Map<MangaTracker, Tracker> =
        if (trackers.isEmpty()) trackers else reachable(manga, trackers, tracks.getTracksByMangaId(manga.id), isByHand)

    /** What the catalog is known not to have isn't reachable by it. */
    private fun reachable(
        manga: Manga,
        trackers: Map<MangaTracker, Tracker>,
        links: List<Track>,
        isByHand: Boolean,
    ): Map<MangaTracker, Tracker> {
        val linked = idsOf(links)
        val named = named(manga, linked)
        val isAsked =
            asksCatalog && (if (isByHand) named + linked else named).keys.any { it in MangaBakaCatalog.ASKED_BY }
        val found = when {
            !isAsked -> emptySet()
            else -> answerOf(manga, named + linked)?.keys ?: MangaBakaCatalog.TRACKERS
        }
        val isPrivate = links.any { it.private }
        return trackers.filter { (site, tracker) ->
            site in named || (site in found && (!isPrivate || tracker.supportsPrivateTracking))
        }
    }

    /**
     * A series of the library: it isn't on the trackers [open], and wasn't taken off those. Ids of it can lead to
     * the ones [byIds]. [leftOut]: why it isn't to be tracked, as [TrackFinder.leftOutAs].
     */
    class InLibrary(
        val manga: Manga,
        val open: Map<MangaTracker, Tracker>,
        val byIds: Map<MangaTracker, Tracker>,
        val isLinked: Boolean,
        val leftOut: NotTracked?,
        val lastRead: Instant?,
    )

    /**
     * The series [isIn] says, else the started ones, that aren't on all of [trackers]. Never those of a locked view or in
     * incognito.
     */
    suspend fun library(
        trackers: Map<MangaTracker, Tracker> = own(),
        isIn: (LibraryManga) -> Boolean = { it.hasStarted },
    ): List<InLibrary> {
        if (trackers.isEmpty()) return emptyList()
        val links = tracks.getTracks().groupBy { it.mangaId }
        return shown(getLibrary.await().filter { isIn(it) && !it.manga.isLocal() }).mapNotNull { series ->
            val manga = series.manga
            val own = links[manga.id].orEmpty()
            val missing = trackers.without(own)
            if (missing.isEmpty()) return@mapNotNull null
            val open = missing.openTo(SeriesKey.of(manga), own.any { it.private })
            val byIds = reachable(manga, open, own, isByHand = false)
            InLibrary(
                manga = manga,
                open = open,
                byIds = byIds,
                isLinked = own.any { trackerOf(it.trackerId) != null },
                leftOut = leftOutAs(manga, own, byIds, trackers),
                lastRead = series.lastRead,
            )
        }
    }

    private suspend fun shown(series: List<LibraryManga>) = shown(series, { it.id }, { it.manga.source })

    /** How many of the series with [ids] are locked or in incognito. */
    suspend fun countHidden(ids: Set<Long>): Int {
        val series = getLibrary.await().filter { it.id in ids && !it.manga.isLocal() }
        return series.size - shown(series).size
    }

    /** Whether [manga] is on a tracker that doesn't link by itself. */
    suspend fun isTracked(manga: Manga): Boolean =
        tracks.getTracksByMangaId(manga.id).any { trackerOf(it.trackerId) != null && loggedIn(it.trackerId) != null }

    /** The links of [manga] to trackers that don't link by themselves. */
    suspend fun links(manga: Manga): List<Track> =
        tracks.getTracksByMangaId(manga.id).filter { trackerOf(it.trackerId) != null }

    /** Whether what is added to [manga] by itself has to be private: he said so, or an entry of it is. */
    suspend fun isPrivate(manga: Manga): Boolean =
        PUBLIC in leftOut(SeriesKey.of(manga)) || links(manga).any { it.private }

    /** The trackers of those of [links] that lead to the entry the source of [manga] names there. */
    fun bySource(manga: Manga, links: List<Track>): Set<Long> {
        val named = named(manga)
        return links.filter { link -> idOf(link)?.let { (site, id) -> named[site] == id } == true }
            .mapTo(HashSet()) { it.trackerId }
    }

    suspend fun unlink(manga: Manga, trackerId: Long) = tracks.delete(manga.id, trackerId)

    fun loggedIn(trackerId: Long): Tracker? = trackerManager.get(trackerId)?.takeIf { it.isLoggedIn }

    fun tracker(trackerId: Long): Tracker? = trackerManager.get(trackerId)

    /** The trackers the user is logged in to, by their ids. */
    fun loggedIn(): Set<Long> = trackerManager.loggedInTrackers().mapTo(HashSet()) { it.id }

    fun nameOf(trackerId: Long): String = trackerManager.get(trackerId)?.name.orEmpty()

    /** The entry with [id] on [tracker], null when it has none. */
    suspend fun entry(tracker: Tracker, id: String): TrackSearch? {
        val site = trackerOf(tracker.id)!!
        if (!isId(site, id)) return null
        return tracker.search(query(site, id)).firstOrNull()
            // Whatever else it found isn't what was asked for
            ?.takeIf { site in NAMED || id.toLongOrNull().let { asked -> asked == null || asked == it.remote_id } }
    }

    /** The ids of the entries [manga] is linked to. */
    private suspend fun linked(manga: Manga): Map<MangaTracker, String> = idsOf(tracks.getTracksByMangaId(manga.id))

    private fun idsOf(links: List<Track>): Map<MangaTracker, String> = links.mapNotNull(::idOf).toMap()

    /**
     * The ids of [manga] on [wanted]: those of [sourceIds], then those the catalog has for them, or [byLinked] for the
     * entries the user linked.
     */
    suspend fun ids(manga: Manga, wanted: Set<MangaTracker>, byLinked: Boolean = false): Map<MangaTracker, String> {
        val linked = linked(manga)
        val named = named(manga, linked)
        if (!asksCatalog || wanted.none { it !in named && it in MangaBakaCatalog.TRACKERS }) return named
        return catalogIds(manga, if (byLinked) linked + named else named, named + linked) + named
    }

    /**
     * The ids that lead to [manga]: of the entries the user linked, on whatever tracker, then those the source names.
     */
    suspend fun allIds(manga: Manga): Map<MangaTracker, String> = linked(manga).let { named(manga, it) + it }

    /** The catalog's id of [manga], null when it has none by any of its [ids]. The user has said that it may be asked. */
    suspend fun onCatalog(manga: Manga, ids: Map<MangaTracker, String>): Long? = catalogIds(
        manga,
        ids.filterKeys {
            it in MangaBakaCatalog.ASKED_BY
        },
        ids,
    )[MangaTracker.MangaBaka]?.toLongOrNull()

    /** The ids the source of [manga] names. */
    fun named(manga: Manga): Map<MangaTracker, String> = manga.trackers.mapValues { (site, id) ->
        MangaBakaCatalog.idOn(site, id.trim())
    }.filter { (site, id) -> isId(site, id) }

    /**
     * Those of [named] that count: none once the user linked another entry than the source names, as the source takes it
     * for another series then.
     */
    suspend fun sourceIds(manga: Manga): Map<MangaTracker, String> = named(manga, linked(manga))

    private fun named(manga: Manga, linked: Map<MangaTracker, String>): Map<MangaTracker, String> =
        // The links of an entry there needn't have the id sources give
        named(manga).takeUnless { SameSeries.differ(it, linked - MangaTracker.Comick) }.orEmpty()

    /** What is known of a series' [ids] without asking anyone; [isAll] when the catalog has no more to say. */
    class Known(val ids: Map<MangaTracker, String>, val isAll: Boolean)

    /**
     * The ids of [manga] that its source names and those the catalog said, by the entries the user linked too. What was
     * known [before] still counts, unless he linked another entry since.
     */
    suspend fun known(manga: Manga, before: Map<MangaTracker, String> = emptyMap()): Known {
        val linked = linked(manga)
        val named = named(manga, linked)
        val said = if (asksCatalog) answerOf(manga, named + linked) else null
        val isAsked = asksCatalog && (named + linked).keys.any { it in MangaBakaCatalog.ASKED_BY }
        val old = before.takeUnless { SameSeries.differ(it, linked - MangaTracker.Comick) }.orEmpty()
        return Known(old + said.orEmpty() + named, isAll = said != null || !isAsked)
    }

    /** What the catalog has for the ids [asked], unless that speaks against those [known] of [manga]. */
    private suspend fun catalogIds(
        manga: Manga,
        asked: Map<MangaTracker, String>,
        known: Map<MangaTracker, String>,
    ): Map<MangaTracker, String> {
        answerOf(manga, known)?.let { return it }
        val ids = asked.entries.sortedBy { it.key }.firstNotNullOfOrNull { (site, id) ->
            // The entry one was merged into has another id than the one asked for
            val others = if (site == MangaTracker.MangaBaka) known - site else known
            catalog.byId(site, id).ifEmpty { null }?.let { SameSeries.byId(others, it)?.ids.orEmpty() }
        }.orEmpty()
        synchronized(answers) {
            answers.hold(answers.get() + (manga.id to Answer(Clock.System.now(), aboutOf(known, ids), ids)))
        }
        return ids
    }

    /** What the catalog said to [known] of [manga] and still holds. */
    private fun answerOf(manga: Manga, known: Map<MangaTracker, String>): Map<MangaTracker, String>? =
        answers.get()[manga.id]?.takeIf {
            known.isNotEmpty() && it.about == aboutOf(known, it.ids) && Clock.System.now() - it.at < FRESH
        }?.ids

    /** [manga] is where it can be: what the catalog said of it is of no more use. */
    suspend fun forgetAnswer(manga: Manga) {
        if (manga.id !in answers.get() || unlinked(manga).isNotEmpty()) return
        synchronized(answers) { answers.hold(answers.get() - manga.id) }
    }

    /** Stores what the catalog said: until then it is only in memory. */
    fun saveAnswers() = synchronized(answers) {
        val now = Clock.System.now()
        val fresh = answers.get().filterValues { now - it.at < FRESH }
        answers.set(
            if (fresh.size <= MOST_KEPT) {
                fresh
            } else {
                fresh.entries.sortedByDescending { it.value.at }.take(MOST_KEPT).associate { it.toPair() }
            },
        )
    }

    /** What of [known] the answer [ids] doesn't say itself: one that is linked by it is no news. */
    private fun aboutOf(known: Map<MangaTracker, String>, ids: Map<MangaTracker, String>): Int =
        known.filter { (site, id) -> ids[site] != id }.mapKeys { it.key.key }.hashCode()

    /** The trackers the series [key] is kept off, by their ids. */
    private fun leftOut(key: SeriesKey): Set<String> =
        seriesSettings.get(key, SeriesSettings.TRACKERS_UNLINKED)?.let(SeriesSettingsImport::decodeSet).orEmpty()

    /**
     * What the user did that keeps [manga] off all his trackers: he took it off, or skipped it where its ids lead. Null
     * where it is on one, or may be put on one.
     */
    suspend fun leftOutAs(manga: Manga): NotTracked? =
        leftOutAs(manga, tracks.getTracksByMangaId(manga.id), ready(manga), own())

    private fun leftOutAs(
        manga: Manga,
        links: List<Track>,
        byIds: Map<MangaTracker, Tracker>,
        trackers: Map<MangaTracker, Tracker>,
    ): NotTracked? {
        val leftOut = leftOut(SeriesKey.of(manga))
        return when {
            leftOut.isEmpty() || links.any { trackerOf(it.trackerId) != null } -> null
            EVERYWHERE in leftOut -> NotTracked.REMOVED
            byIds.isEmpty() && trackers.values.any { "${it.id}" in leftOut } -> NotTracked.SKIPPED
            else -> null
        }
    }

    /** Keeps [manga] off the trackers with [ids]. */
    fun leaveOut(manga: Manga, ids: Set<Long>) = setLeftOut(manga, ids.mapTo(HashSet()) { "$it" })

    /** Keeps [manga] off all trackers, also those the user logs in to later. */
    fun leaveOutEverywhere(manga: Manga) = setLeftOut(manga, loggedIn().mapTo(HashSet()) { "$it" } + EVERYWHERE)

    /**
     * What is added to [manga] by itself is private from now on, also on trackers the user logs in to later, and those
     * without private entries are left out; or, not [isPrivate], no longer because he said so.
     */
    fun keepPrivate(manga: Manga, isPrivate: Boolean = true) {
        val leftOut = leftOut(SeriesKey.of(manga))
        store(manga, if (isPrivate) leftOut + PUBLIC else leftOut - PUBLIC)
    }

    /** The user put [manga] on the trackers with [ids] himself, null for wherever it can be. */
    fun letIn(manga: Manga, ids: Set<Long>? = null) {
        val leftOut = leftOut(SeriesKey.of(manga))
        if (leftOut.isEmpty()) return
        store(manga, if (ids == null) emptySet() else leftOut - ids.mapTo(HashSet()) { "$it" } - EVERYWHERE)
    }

    private fun setLeftOut(manga: Manga, trackers: Set<String>) {
        if (trackers.isNotEmpty()) store(manga, leftOut(SeriesKey.of(manga)) + trackers)
    }

    private fun store(manga: Manga, leftOut: Set<String>) = seriesSettings.set(
        SeriesKey.of(manga),
        SeriesSettings.TRACKERS_UNLINKED,
        leftOut.ifEmpty { null }?.let(SeriesSettingsImport::encodeSet),
    )

    /** What the catalog said [at] a time to a series [about] whom this was known. */
    @Serializable
    private data class Answer(val at: Instant, val about: Int, val ids: Map<MangaTracker, String>)

    companion object {
        /** How long an answer holds. */
        val FRESH = 30.days

        /** More than a library has that it lacks: those it forgot would be asked about again after each yes. */
        private const val MOST_KEPT = 5000

        /** Among the trackers a series is kept off: all there will ever be. */
        private const val EVERYWHERE = "all"

        /** Among them too: all without private entries. Any other gets a private one. */
        private const val PUBLIC = "public"

        /** The site of the tracker with Mihon's [id], when series can be looked up on it by id. */
        fun trackerOf(id: Long): MangaTracker? =
            if (id == AnimePlanet.ID) MangaTracker.AnimePlanet else SourceLink.trackerOf(id)

        /** The id that finds [entry] again, as [TrackFinder.entry] takes it. */
        fun idOf(site: MangaTracker, entry: DbTrack): String = idOf(site, entry.remote_id, entry.tracking_url)

        private fun idOf(track: Track): Pair<MangaTracker, String>? =
            trackerOf(track.trackerId)?.let { it to idOf(it, track.remoteId, track.remoteUrl) }

        // Those of some aren't numbers
        private fun idOf(site: MangaTracker, id: Long, url: String): String =
            if (site in NAMED) url.trimEnd('/').substringAfterLast('/') else "$id"

        /** Whether [id] can be one on [site]. These would look for the words of any other. */
        private fun isId(site: MangaTracker, id: String): Boolean =
            if (site in NUMBERED) id.toIntOrNull() != null else id.isNotEmpty()

        private val NUMBERED = setOf(
            MangaTracker.AniList,
            MangaTracker.MyAnimeList,
            MangaTracker.Shikimori,
            MangaTracker.Bangumi,
            MangaTracker.MangaBaka,
        )
        private val NAMED = setOf(MangaTracker.AnimePlanet, MangaTracker.Hikka, MangaTracker.Comick)

        /** What finds the entry with [id] in the search of [site]'s tracker. */
        private fun query(site: MangaTracker, id: String): String =
            if (site == MangaTracker.AnimePlanet) "${AnimePlanetApi.BASE_URL}/manga/$id" else "id:$id"
    }
}
