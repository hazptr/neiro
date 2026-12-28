package neiro.track

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.source.interactor.GetIncognitoState
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.data.track.model.TrackSearch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import neiro.library.HiddenSeries
import neiro.library.SeriesKey
import neiro.series.SeriesSettings
import neiro.series.SeriesSettingsImport
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.manga.interactor.GetLibraryManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaTracker
import tachiyomi.domain.track.model.Track
import tachiyomi.domain.track.repository.TrackRepository
import tachiyomi.source.local.isLocal
import kotlin.time.Clock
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
    private val catalog: MangaBakaCatalog,
    private val said: TrackingAnswers,
    private val getLibrary: GetLibraryManga,
    preferenceStore: PreferenceStore,
) {
    /** Whether the catalog may be asked. */
    val asksCatalog: Boolean get() = said.matchesWithMangaBaka()

    /** What the catalog said, by series id. */
    private val answers = preferenceStore.getObjectFromString(
        key = Preference.appStateKey("neiro_auto_tracking_answers"),
        defaultValue = emptyMap(),
        serializer = { Json.encodeToString(it) },
        deserializer = { Json.decodeFromString<Map<Long, Answer>>(it) },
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

    /** Those of [unlinked] that [manga] may be put on without the user having picked them. */
    suspend fun open(manga: Manga): Map<MangaTracker, Tracker> {
        if (!manga.favorite || manga.isLocal()) return emptyMap()
        // Lists are often public
        if (HiddenSeries.awaitNotifiable(listOf(manga)) { it.id }.isEmpty()) return emptyMap()
        return unlinked(manga).notLeftOut(manga)
    }

    private fun Map<MangaTracker, Tracker>.notLeftOut(manga: Manga): Map<MangaTracker, Tracker> {
        val leftOut = leftOut(manga)
        return if (EVERYWHERE in leftOut) emptyMap() else filterValues { "${it.id}" !in leftOut }
    }

    /**
     * The trackers [manga] is to be put on now, those it has or can get an id for: the ones the library is tracked on,
     * or [isByHand], as the user said so for this series, all. Then an entry he linked counts like an id of the source.
     */
    suspend fun missing(manga: Manga, isByHand: Boolean = false): Map<MangaTracker, Tracker> {
        if (isByHand) return reachable(manga, unlinked(manga).notLeftOut(manga), isByHand = true)
        val trackedOn = said.trackedOn()
        if (trackedOn.isEmpty()) return emptyMap()
        return reachable(manga, open(manga).filterValues { it.id in trackedOn })
    }

    /** Whether the ids of [manga] lead anywhere, also where the user took it off before. */
    suspend fun hasIds(manga: Manga): Boolean = reachable(manga, unlinked(manga), isByHand = true).isNotEmpty()

    /** Those the user is to be asked about for [manga]: the others that it can be put on. */
    suspend fun offered(manga: Manga): Map<MangaTracker, Tracker> {
        val trackedOn = said.trackedOn()
        return reachable(manga, open(manga).filterValues { it.id !in trackedOn }, isByHand = true)
    }

    private suspend fun reachable(
        manga: Manga,
        trackers: Map<MangaTracker, Tracker>,
        isByHand: Boolean = false,
    ): Map<MangaTracker, Tracker> {
        if (trackers.isEmpty()) return trackers
        return reachable(manga, trackers, linked(manga), isByHand, kept())
    }

    /** What the catalog is known not to have isn't reachable by it. */
    private fun reachable(
        manga: Manga,
        trackers: Map<MangaTracker, Tracker>,
        linked: Map<MangaTracker, String>,
        isByHand: Boolean,
        kept: Map<Long, Answer>,
    ): Map<MangaTracker, Tracker> {
        val named = named(manga)
        val isAsked =
            asksCatalog && (if (isByHand) named + linked else named).keys.any { it in MangaBakaCatalog.ASKED_BY }
        val found = when {
            !isAsked -> emptySet()
            else -> kept[manga.id]?.takeIf { it.about == aboutOf(named + linked) }?.ids?.keys
                ?: MangaBakaCatalog.TRACKERS
        }
        return trackers.filterKeys { it in named || it in found }
    }

    /**
     * A started series of the library and the trackers it can be put on; [isAsked]: some of them only by the catalog.
     */
    class InLibrary(val manga: Manga, val trackers: Map<MangaTracker, Tracker>, val isAsked: Boolean)

    /**
     * The started series that can be put on one of the trackers [on]. Never those of a locked view, in incognito, or
     * that the user took off.
     */
    suspend fun library(on: Set<Long>): List<InLibrary> {
        val trackers = own().filterValues { it.id in on }
        if (trackers.isEmpty()) return emptyList()
        val links = tracks.getTracks().groupBy { it.mangaId }
        val kept = kept()
        val isIncognito = HashMap<Long, Boolean>()
        val started = getLibrary.await().filter { it.hasStarted && !it.manga.isLocal() }
        return HiddenSeries.awaitNotifiable(started) { it.id }.mapNotNull { (manga) ->
            if (isIncognito.getOrPut(manga.source) { isIncognito(manga) }) return@mapNotNull null
            val own = links[manga.id].orEmpty()
            val linked = own.mapNotNull(::idOf).toMap()
            val missing = reachable(manga, trackers.without(own).notLeftOut(manga), linked, isByHand = false, kept)
            if (missing.isEmpty()) return@mapNotNull null
            InLibrary(manga, missing, isAsked = !named(manga).keys.containsAll(missing.keys))
        }
    }

    /** Whether [manga] is on a tracker that doesn't link by itself. */
    suspend fun isTracked(manga: Manga): Boolean =
        tracks.getTracksByMangaId(manga.id).any { trackerOf(it.trackerId) != null && loggedIn(it.trackerId) != null }

    suspend fun isIncognito(manga: Manga): Boolean = incognito.await(manga.source)

    /** The links of [manga] to trackers that don't link by themselves. */
    suspend fun links(manga: Manga): List<Track> =
        tracks.getTracksByMangaId(manga.id).filter { trackerOf(it.trackerId) != null }

    suspend fun unlink(manga: Manga, trackerId: Long) = tracks.delete(manga.id, trackerId)

    fun loggedIn(trackerId: Long): Tracker? = trackerManager.get(trackerId)?.takeIf { it.isLoggedIn }

    /** The trackers the user is logged in to, by their ids. */
    fun loggedIn(): Set<Long> = trackerManager.loggedInTrackers().mapTo(HashSet()) { it.id }

    fun nameOf(trackerId: Long): String = trackerManager.get(trackerId)?.name.orEmpty()

    /** The entry with [id] on [tracker], null when it has none. */
    suspend fun entry(tracker: Tracker, id: String): TrackSearch? =
        tracker.search(query(trackerOf(tracker.id)!!, id)).firstOrNull()

    /** The ids of the entries [manga] is linked to. */
    private suspend fun linked(manga: Manga): Map<MangaTracker, String> =
        tracks.getTracksByMangaId(manga.id).mapNotNull(::idOf).toMap()

    /**
     * The ids of [manga] on [wanted]: those its source names, then those the catalog has for them, or [byLinked] for
     * the entries the user linked.
     */
    suspend fun ids(
        manga: Manga,
        wanted: Set<MangaTracker>,
        byLinked: Boolean = false,
    ): Map<MangaTracker, String> {
        val named = named(manga)
        if (!asksCatalog || wanted.none { it !in named && it in MangaBakaCatalog.TRACKERS }) return named
        val linked = linked(manga)
        // Where the user linked another entry than the source names, the source's isn't followed
        return catalogIds(manga, if (byLinked) linked + named else named, named + linked) + named
    }

    /** The id of [manga] on [site]: the one it is linked to, else the source's, else one the catalog has for others. */
    suspend fun idOn(site: MangaTracker, manga: Manga): String? {
        val linked = linked(manga)
        linked[site]?.let { return it }
        val named = named(manga)
        if (named.isNotEmpty()) ids(manga, setOf(site))[site]?.let { return it }
        return linked.firstNotNullOfOrNull { (other, id) -> idsBy(other, id)[site] }
    }

    /** The ids the source of [manga] names. */
    fun named(manga: Manga): Map<MangaTracker, String> =
        manga.trackers.mapValues { (site, id) ->
            MangaBakaCatalog.idOn(site, id.trim())
        }.filterValues { it.isNotEmpty() }

    /** The ids of the entry with [id] on [site] on the others. */
    suspend fun idsBy(site: MangaTracker, id: String): Map<MangaTracker, String> {
        if (!asksCatalog || site !in MangaBakaCatalog.TRACKERS) return emptyMap()
        return SameSeries.byId(mapOf(site to id), catalog.byId(site, id))?.ids.orEmpty()
    }

    /** What the catalog has for the ids [asked], unless that speaks against those [known] of [manga]. */
    private suspend fun catalogIds(
        manga: Manga,
        asked: Map<MangaTracker, String>,
        known: Map<MangaTracker, String>,
    ): Map<MangaTracker, String> {
        val about = aboutOf(known)
        kept()[manga.id]?.takeIf { it.about == about }?.let { return it.ids }
        val ids = asked.entries.sortedBy { it.key }.firstNotNullOfOrNull { (site, id) ->
            // The entry one was merged into has another id than the one asked for
            val others = if (site == MangaTracker.MangaBaka) known - site else known
            catalog.byId(site, id).ifEmpty { null }?.let { SameSeries.byId(others, it)?.ids.orEmpty() }
        }.orEmpty()
        synchronized(answers) {
            val all = kept() + (manga.id to Answer(Clock.System.now(), about, ids))
            answers.set(all.entries.sortedByDescending { it.value.at }.take(MOST_KEPT).associate { it.toPair() })
        }
        return ids
    }

    /** What the catalog said and still holds. */
    private fun kept(): Map<Long, Answer> {
        val now = Clock.System.now()
        return answers.get().filterValues { now - it.at < FRESH }
    }

    private fun aboutOf(known: Map<MangaTracker, String>): Int = known.mapKeys { it.key.key }.hashCode()

    /** The trackers [manga] is kept off, by their ids. */
    private fun leftOut(manga: Manga): Set<String> =
        seriesSettings.get(
            SeriesKey.of(manga),
            SeriesSettings.TRACKERS_UNLINKED,
        )?.let(SeriesSettingsImport::decodeSet).orEmpty()

    /** Keeps [manga] off the trackers with [ids]. */
    fun leaveOut(manga: Manga, ids: Set<Long>) = setLeftOut(manga, ids.mapTo(HashSet()) { "$it" })

    /** Keeps [manga] off all trackers, also those the user logs in to later. */
    fun leaveOutEverywhere(manga: Manga) = setLeftOut(manga, loggedIn().mapTo(HashSet()) { "$it" } + EVERYWHERE)

    /** The user put [manga] on the trackers with [ids] himself, null for wherever it can be. */
    fun letIn(manga: Manga, ids: Set<Long>? = null) {
        val leftOut = leftOut(manga)
        if (leftOut.isEmpty()) return
        val left = if (ids == null) emptySet() else leftOut - ids.mapTo(HashSet()) { "$it" } - EVERYWHERE
        seriesSettings.set(
            SeriesKey.of(manga),
            SeriesSettings.TRACKERS_UNLINKED,
            left.ifEmpty { null }?.let(SeriesSettingsImport::encodeSet),
        )
    }

    fun onMigrated(current: Manga, target: Manga) = setLeftOut(target, leftOut(current))

    private fun setLeftOut(manga: Manga, trackers: Set<String>) {
        if (trackers.isEmpty()) return
        seriesSettings.set(
            SeriesKey.of(manga),
            SeriesSettings.TRACKERS_UNLINKED,
            SeriesSettingsImport.encodeSet(leftOut(manga) + trackers),
        )
    }

    /** What the catalog said [at] a time to a series [about] whom this was known. */
    @Serializable
    private data class Answer(val at: Instant, val about: Int, val ids: Map<MangaTracker, String>)

    companion object {
        /** How long an answer holds. */
        val FRESH = 30.days

        private const val MOST_KEPT = 1000

        /** Among the trackers a series is kept off: all there will ever be. */
        private const val EVERYWHERE = "all"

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

        private val NAMED = setOf(MangaTracker.AnimePlanet, MangaTracker.Hikka, MangaTracker.Comick)

        /** What finds the entry with [id] in the search of [site]'s tracker. */
        private fun query(site: MangaTracker, id: String): String =
            if (site == MangaTracker.AnimePlanet) "${AnimePlanetApi.BASE_URL}/manga/$id" else "id:$id"
    }
}
