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
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaTracker
import tachiyomi.domain.track.model.Track
import tachiyomi.domain.track.repository.TrackRepository
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant
import eu.kanade.tachiyomi.data.database.models.Track as DbTrack

/**
 * Finds the entries of a series on the trackers the user is logged in to, for [AutoTracking] and [AskTracking]. It starts
 * from the ids the series' source names, and with [matchOthers] finds the other trackers' by them.
 */
@Inject
@SingleIn(AppScope::class)
class TrackFinder(
    private val tracks: TrackRepository,
    private val trackerManager: TrackerManager,
    private val seriesSettings: SeriesSettings,
    private val incognito: GetIncognitoState,
    private val catalog: MangaBakaCatalog,
    preferenceStore: PreferenceStore,
) {
    /** Whether the catalog is asked for ids on other trackers. */
    val matchOthers = preferenceStore.getBoolean("pref_neiro_match_trackers", false)

    /** What the catalog said, by series id. */
    private val answers = preferenceStore.getObjectFromString(
        key = Preference.appStateKey("neiro_auto_tracking_answers"),
        defaultValue = emptyMap(),
        serializer = { Json.encodeToString(it) },
        deserializer = { Json.decodeFromString<Map<Long, Answer>>(it) },
    )

    /** The trackers [manga] isn't on, in their order in the settings. */
    suspend fun unlinked(manga: Manga): Map<MangaTracker, Tracker> {
        val taken = tracks.getTracksByMangaId(manga.id).map { it.trackerId }
        return trackerManager.loggedInTrackers()
            .filter { it.id !in taken }
            .mapNotNull { tracker -> trackerOf(tracker.id)?.let { it to tracker } }
            .toMap()
    }

    /** Those of [unlinked] that [manga] may be put on without the user having picked them. */
    suspend fun open(manga: Manga): Map<MangaTracker, Tracker> {
        if (!manga.favorite) return emptyMap()
        // Lists are often public
        if (HiddenSeries.awaitNotifiable(listOf(manga)) { it.id }.isEmpty()) return emptyMap()
        val leftOut = leftOut(manga)
        return unlinked(manga).filterValues { "${it.id}" !in leftOut }
    }

    /**
     * Those of [open] that [manga] has or can get an id for from its source, or [byLinked] from an entry the user linked:
     * one search is enough for the catalog to know the others.
     */
    suspend fun missing(manga: Manga, byLinked: Boolean = false): Map<MangaTracker, Tracker> {
        val named = named(manga).keys
        val known = if (byLinked && matchOthers.get()) named + linked(manga).keys else named
        val isMatched = matchOthers.get() && known.any { it in MangaBakaCatalog.TRACKERS }
        if (named.isEmpty() && !isMatched) return emptyMap()
        return open(manga).filterKeys { isMatched || it in named }
    }

    /** Whether [manga] is on a tracker that doesn't link by itself. */
    suspend fun isTracked(manga: Manga): Boolean =
        tracks.getTracksByMangaId(manga.id).any { trackerOf(it.trackerId) != null && loggedIn(it.trackerId) != null }

    suspend fun isIncognito(manga: Manga): Boolean = incognito.await(manga.source)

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
     * The ids of [manga] on [wanted]: those its source names, then those the catalog has for them, or [byLinked] for the
     * entries the user linked.
     */
    suspend fun ids(
        manga: Manga,
        wanted: Set<MangaTracker>,
        byLinked: Boolean = false,
    ): Map<MangaTracker, String> {
        val named = named(manga)
        if (!matchOthers.get() || wanted.none { it !in named && it in MangaBakaCatalog.TRACKERS }) return named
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
        if (!matchOthers.get() || site !in MangaBakaCatalog.TRACKERS) return emptyMap()
        return SameSeries.byId(mapOf(site to id), catalog.byId(site, id))?.ids.orEmpty()
    }

    /** What the catalog has for the ids [asked], unless that speaks against those [known] of [manga]. */
    private suspend fun catalogIds(
        manga: Manga,
        asked: Map<MangaTracker, String>,
        known: Map<MangaTracker, String>,
    ): Map<MangaTracker, String> {
        val about = known.mapKeys { it.key.key }.hashCode()
        val now = Clock.System.now()
        val kept = answers.get().filterValues { now - it.at < FRESH }
        kept[manga.id]?.takeIf { it.about == about }?.let { return it.ids }
        val found = asked.entries.sortedBy { it.key }.firstNotNullOfOrNull { (site, id) ->
            catalog.byId(site, id).ifEmpty { null }
        }
        val ids = SameSeries.byId(known, found.orEmpty())?.ids.orEmpty()
        answers.set(kept + (manga.id to Answer(now, about, ids)))
        return ids
    }

    /** The trackers [manga] is kept off, by their ids. */
    private fun leftOut(manga: Manga): Set<String> =
        seriesSettings.get(
            SeriesKey.of(manga),
            SeriesSettings.TRACKERS_UNLINKED,
        )?.let(SeriesSettingsImport::decodeSet).orEmpty()

    /** Keeps [manga] off the trackers with [ids]. */
    fun leaveOut(manga: Manga, ids: Set<Long>) = setLeftOut(manga, ids.mapTo(HashSet()) { "$it" })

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
        val FRESH = 7.days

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
