package neiro.track

import android.app.Application
import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.track.model.AutoTrackState
import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.network.HttpException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import logcat.LogPriority
import mihon.core.metro.AppCoroutineScope
import mihon.core.metro.metroGraph
import neiro.library.HiddenSeries
import neiro.library.SeriesKey
import neiro.names.SeriesName
import neiro.series.SeriesSettings
import neiro.series.SeriesSettingsImport
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaTracker
import tachiyomi.domain.track.model.Track
import tachiyomi.domain.track.repository.TrackRepository
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/**
 * Tracks a series on the trackers the user is logged in to, once it is in the library and has a read chapter. Off
 * unless the user turns it on. Only an entry that is surely the series is linked ([SameSeries]), and one already on the
 * user's list stays as it is ([ListEntry]). A tracker unlinked by hand isn't linked to that series again.
 */
@Inject
@SingleIn(AppScope::class)
class AutoTracking(
    private val context: Context,
    @AppCoroutineScope private val appScope: CoroutineScope,
    private val getManga: GetManga,
    private val getChapters: GetChaptersByMangaId,
    private val tracks: TrackRepository,
    private val trackerManager: TrackerManager,
    private val trackPreferences: TrackPreferences,
    private val seriesSettings: SeriesSettings,
    private val catalog: MangaBakaCatalog,
    private val listEntry: ListEntry,
    preferenceStore: PreferenceStore,
) {
    val isOn = preferenceStore.getBoolean("pref_neiro_auto_tracking", false)

    /** The series still to be looked at, by id. */
    private val waiting = preferenceStore.getStringSet(
        Preference.appStateKey("neiro_auto_tracking_waiting"),
        emptySet(),
    )

    // One that was replaced still finishes the entry it's at
    private val running = Mutex()

    /** What the catalog said, by series id. */
    private val answers = preferenceStore.getObjectFromString(
        key = Preference.appStateKey("neiro_auto_tracking_answers"),
        defaultValue = emptyMap(),
        serializer = { Json.encodeToString(it) },
        deserializer = { Json.decodeFromString<Map<Long, Answer>>(it) },
    )

    /** The series [mangaId] was added to the library. */
    fun onAdded(mangaId: Long) {
        appScope.launch { consider(mangaId) }
    }

    /** A chapter of the series [mangaId] was read, outside incognito mode. */
    fun onRead(mangaId: Long) {
        if (trackPreferences.autoUpdateTrack.get()) appScope.launch { consider(mangaId) }
    }

    /** Chapters of the series [mangaIds] were marked as read. */
    fun onMarkedRead(mangaIds: Set<Long>) {
        if (trackPreferences.autoUpdateTrackOnMarkRead.get() != AutoTrackState.ALWAYS) return
        appScope.launch { mangaIds.forEach { consider(it) } }
    }

    /** The user unlinked the series [mangaId] from a tracker. */
    fun onUnlinked(mangaId: Long, trackerId: Long) {
        appScope.launch { getManga.await(mangaId)?.let { setUnlinked(it, setOf("$trackerId")) } }
    }

    /** [current] was migrated to [target]. */
    fun onMigrated(current: Manga, target: Manga) = setUnlinked(target, unlinked(current))

    /** Puts the series [mangaId] in line if there is a tracker it isn't on yet. */
    internal suspend fun consider(mangaId: Long) {
        if (!isOn.get()) return
        if (getManga.await(mangaId)?.let { missing(it) }.isNullOrEmpty()) return
        synchronized(waiting) { waiting.set(waiting.get() + "$mangaId") }
        AutoTrackingWorker.start(context)
    }

    /** Goes through the series in line. Returns whether none is left for another try. */
    suspend fun run(): Boolean = running.withLock {
        for (id in waiting.get()) {
            try {
                if (!track(id.toLong())) continue
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logcat(LogPriority.WARN, e) { "Automatic tracking put off" }
                if (e is HttpException && e.code == TOO_MANY_REQUESTS) break
                continue
            }
            synchronized(waiting) { waiting.set(waiting.get() - id) }
        }
        waiting.get().isEmpty()
    }

    /** The trackers [manga] is to be put on. */
    private suspend fun missing(manga: Manga): Map<MangaTracker, Tracker> {
        if (!isOn.get() || !manga.favorite || getChapters.await(manga.id).none { it.read }) return emptyMap()
        // Lists are often public
        if (HiddenSeries.awaitNotifiable(listOf(manga)) { it.id }.isEmpty()) return emptyMap()
        val taken =
            tracks.getTracksByMangaId(manga.id).map { it.trackerId } + unlinked(manga).mapNotNull(String::toLongOrNull)
        return trackerManager.loggedInTrackers()
            .filter { it.id !in taken }
            .mapNotNull { tracker -> trackerOf(tracker.id)?.let { it to tracker } }
            .toMap()
    }

    /** Returns false when a tracker has to be tried again. */
    private suspend fun track(mangaId: Long): Boolean {
        val manga = getManga.await(mangaId) ?: return true
        val missing = missing(manga)
        if (missing.isEmpty()) return true
        val ids = ids(manga, missing.keys)
        return missing.map { (site, tracker) ->
            val id = ids[site] ?: return@map true
            try {
                tracker.search(query(site, id)).firstOrNull()?.let { listEntry.link(tracker, it, mangaId) }
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Mihon's trackers throw errors too, for a status they don't know
                logcat(LogPriority.WARN, e) { "${tracker.name}: automatic tracking failed" }
                e is HttpException && e.code == NOT_FOUND
            }
        }.all { it }
    }

    /** The ids of [manga] on [wanted]: those its source names, then those of its entry in the catalog. */
    private suspend fun ids(manga: Manga, wanted: Set<MangaTracker>): Map<MangaTracker, String> {
        val named = manga.trackers.mapValues { (site, id) ->
            MangaBakaCatalog.idOn(site, id.trim())
        }.filterValues { it.isNotEmpty() }
        if (wanted.none { it !in named && it in MangaBakaCatalog.TRACKERS }) return named
        // What the user linked says more than what the source does
        val known = named + tracks.getTracksByMangaId(manga.id).mapNotNull(::idOf)
        return catalogIds(manga, known) + named
    }

    private suspend fun catalogIds(manga: Manga, known: Map<MangaTracker, String>): Map<MangaTracker, String> {
        val about = listOf(SeriesName.all(manga), manga.author, manga.artist, known.mapKeys { it.key.key }).hashCode()
        val now = Clock.System.now()
        val kept = answers.get().filterValues { now - it.at < KEPT }
        kept[manga.id]?.takeIf { it.about == about }?.let { return it.ids }
        val entry = known.entries.sortedBy { it.key }.firstNotNullOfOrNull { (site, id) ->
            catalog.byId(site, id).ifEmpty { null }
        }.let { found ->
            if (found != null) {
                SameSeries.byId(known, found)
            } else if (manga.author.isNullOrBlank() && manga.artist.isNullOrBlank()) {
                null
            } else {
                SameSeries.byName(manga, known, catalog.byTitle(manga.title))
            }
        }
        val ids = entry?.ids.orEmpty()
        answers.set(kept + (manga.id to Answer(now, about, ids)))
        return ids
    }

    private fun idOf(track: Track): Pair<MangaTracker, String>? = when (val site = trackerOf(track.trackerId)) {
        MangaTracker.AnimePlanet -> site to track.remoteUrl.substringAfterLast('/')
        in MangaBakaCatalog.TRACKERS -> site!! to "${track.remoteId}"
        else -> null
    }

    private fun unlinked(manga: Manga): Set<String> =
        seriesSettings.get(
            SeriesKey.of(manga),
            SeriesSettings.TRACKERS_UNLINKED,
        )?.let(SeriesSettingsImport::decodeSet).orEmpty()

    private fun setUnlinked(manga: Manga, trackers: Set<String>) {
        if (trackers.isEmpty()) return
        seriesSettings.set(
            SeriesKey.of(manga),
            SeriesSettings.TRACKERS_UNLINKED,
            SeriesSettingsImport.encodeSet(unlinked(manga) + trackers),
        )
    }

    /** What the catalog said [at] a time to a series [about] whom this was known. */
    @Serializable
    private data class Answer(val at: Instant, val about: Int, val ids: Map<MangaTracker, String>)

    companion object {
        private const val NOT_FOUND = 404
        private const val TOO_MANY_REQUESTS = 429
        private val KEPT = 7.days

        val instance: AutoTracking by lazy { Injekt.get<Application>().metroGraph<AutoTrackingGraph>().autoTracking }

        /** The site of the tracker with Mihon's [id], when series can be looked up on it by id. */
        private fun trackerOf(id: Long): MangaTracker? =
            if (id == AnimePlanet.ID) MangaTracker.AnimePlanet else SourceLink.trackerOf(id)

        /** What finds the entry with [id] in the search of [site]'s tracker. */
        private fun query(site: MangaTracker, id: String): String =
            if (site == MangaTracker.AnimePlanet) "${AnimePlanetApi.BASE_URL}/manga/$id" else "id:$id"
    }
}

@ContributesTo(AppScope::class)
interface AutoTrackingGraph {
    val autoTracking: AutoTracking
}
