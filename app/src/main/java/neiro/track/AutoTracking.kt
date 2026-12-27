package neiro.track

import android.app.Application
import android.content.Context
import dev.icerock.moko.resources.StringResource
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.track.model.AutoTrackState
import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.network.HttpException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import logcat.LogPriority
import mihon.core.metro.AppCoroutineScope
import mihon.core.metro.metroGraph
import neiro.library.SeriesKey
import neiro.series.SeriesSettings
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.getEnum
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaTracker
import tachiyomi.i18n.MR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/** How a series whose source names it on a tracker gets onto those the user is logged in to. */
enum class StartTracking(val title: StringResource) {
    /** What is found is shown where the series is, and linked when the user says so ([AskTracking]). */
    ASK(MR.strings.neiro_tracking_ask),

    /** Linked once the series is in the library and has a read chapter ([AutoTracking]). */
    AUTOMATIC(MR.strings.neiro_tracking_automatic),
    OFF(MR.strings.off),
}

/**
 * Links series to their entries on trackers without anyone waiting for it: those the user picked ([track]), and with
 * [StartTracking.AUTOMATIC] those in the library with a read chapter whose source names an id. One already on the user's list stays as it is
 * ([ListEntry]). A tracker unlinked by hand isn't linked to that series again.
 */
@Inject
@SingleIn(AppScope::class)
class AutoTracking(
    private val context: Context,
    @AppCoroutineScope private val appScope: CoroutineScope,
    private val getManga: GetManga,
    private val getChapters: GetChaptersByMangaId,
    private val trackPreferences: TrackPreferences,
    private val seriesSettings: SeriesSettings,
    private val finder: TrackFinder,
    private val listEntry: ListEntry,
    preferenceStore: PreferenceStore,
) {
    val start = preferenceStore.getEnum("pref_neiro_start_tracking", StartTracking.ASK)
    val matchOthers get() = finder.matchOthers

    /** The series still to be looked at, by id. */
    private val waiting = preferenceStore.getStringSet(
        Preference.appStateKey("neiro_auto_tracking_waiting"),
        emptySet(),
    )

    /** The series it was tried for and that aren't linked, by id: the user may track them. */
    val failed = preferenceStore.getStringSet(Preference.appStateKey("neiro_auto_tracking_failed"), emptySet())

    /** What the user picked and isn't linked yet, by series id. */
    private val picked = preferenceStore.getObjectFromString(
        key = Preference.appStateKey("neiro_tracking_picked"),
        defaultValue = emptyMap(),
        serializer = { Json.encodeToString(it) },
        deserializer = { Json.decodeFromString<Map<Long, List<Pick>>>(it) },
    )

    private val mutableAdded = MutableSharedFlow<Long>(extraBufferCapacity = 8)

    /** The series being added to the library, one by one, while the user is asked about them. */
    val added: SharedFlow<Long> = mutableAdded.asSharedFlow()

    // One that was replaced still finishes the entry it's at
    private val running = Mutex()

    /** The series [mangaId] was added to the library. */
    fun onAdded(mangaId: Long) {
        appScope.launch { if (start.get() == StartTracking.ASK) mutableAdded.emit(mangaId) else consider(mangaId) }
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
        appScope.launch { getManga.await(mangaId)?.let { finder.leaveOut(it, setOf(trackerId)) } }
    }

    /** [current] was migrated to [target]. */
    fun onMigrated(current: Manga, target: Manga) {
        finder.onMigrated(current, target)
        seriesSettings.get(SeriesKey.of(current), SeriesSettings.TRACKING_ASKED)?.let {
            seriesSettings.set(SeriesKey.of(target), SeriesSettings.TRACKING_ASKED, it)
        }
    }

    /** What was picked for the series [mangaId], until it is linked. */
    fun picks(mangaId: Long): Flow<List<Pick>> = picked.changes().map { it[mangaId].orEmpty() }.distinctUntilChanged()

    /** Links the series [mangaId] to [picks], as soon as there is a connection. */
    fun track(mangaId: Long, picks: List<Pick>) {
        change(mangaId) { all -> all.filter { old -> picks.none { it.trackerId == old.trackerId } } + picks }
        AutoTrackingWorker.start(context)
    }

    /** The user was told what of the series [mangaId] didn't get linked. */
    fun forgetFailed(mangaId: Long) = change(mangaId) { all -> all.filterNot { it.hasFailed } }

    private fun change(mangaId: Long, to: (List<Pick>) -> List<Pick>) = synchronized(picked) {
        val all = picked.get()
        val now = to(all[mangaId].orEmpty())
        picked.set(if (now.isEmpty()) all - mangaId else all + (mangaId to now))
    }

    /** Puts the series [mangaId] in line if there is a tracker it isn't on yet. */
    internal suspend fun consider(mangaId: Long) {
        val manga = getManga.await(mangaId) ?: return
        if (missing(manga).isEmpty() || finder.isIncognito(manga)) return
        synchronized(waiting) { waiting.set(waiting.get() + "$mangaId") }
        AutoTrackingWorker.start(context)
    }

    /** Goes through what was picked and the series in line. Returns whether none is left for another try. */
    suspend fun run(): Boolean = running.withLock {
        for ((id, picks) in picked.get()) {
            picks.filterNot { it.hasFailed }.forEach { link(id, it) }
        }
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
            if (getManga.await(id.toLong())?.let { finder.isTracked(it) } == false) failed.set(failed.get() + id)
        }
        waiting.get().isEmpty() && picked.get().values.flatten().all { it.hasFailed }
    }

    /** What was picked and still isn't linked won't be tried again. */
    fun giveUp() {
        picked.get().keys.forEach { id -> change(id) { all -> all.map { it.copy(hasFailed = true) } } }
        failed.set(failed.get() + waiting.get())
    }

    private suspend fun link(mangaId: Long, pick: Pick) {
        val tracker = finder.loggedIn(pick.trackerId)
        val isLinked = if (tracker == null || getManga.await(mangaId) == null) {
            // Nothing to link any more
            true
        } else {
            link(tracker, pick, mangaId) ?: return
        }
        change(mangaId) { all ->
            if (isLinked) all - pick else all.map { if (it == pick) it.copy(hasFailed = true) else it }
        }
    }

    /** The trackers [manga] is to be put on by itself. */
    private suspend fun missing(manga: Manga): Map<MangaTracker, Tracker> {
        if (start.get() != StartTracking.AUTOMATIC || getChapters.await(manga.id).none { it.read }) return emptyMap()
        return finder.missing(manga)
    }

    /** Returns false when a tracker has to be tried again. */
    private suspend fun track(mangaId: Long): Boolean {
        val manga = getManga.await(mangaId) ?: return true
        val missing = missing(manga)
        if (missing.isEmpty()) return true
        val ids = finder.ids(manga, missing.keys)
        return missing.map { (site, tracker) ->
            ids[site]?.let { link(tracker, Pick(tracker.id, it), mangaId) != null }
                ?: true
        }
            .all { it }
    }

    /** Whether [tracker] has the entry of [pick], which is linked then; null when it has to be tried again. */
    private suspend fun link(tracker: Tracker, pick: Pick, mangaId: Long): Boolean? = try {
        val entry = finder.entry(tracker, pick.id)
        entry?.private = pick.isPrivate
        entry?.let { listEntry.link(tracker, it, mangaId, pick.isChange) }
        entry != null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        // Mihon's trackers throw errors too, for a status they don't know
        logcat(LogPriority.WARN, e) { "${tracker.name}: linking failed" }
        false.takeIf { e is HttpException && e.code == NOT_FOUND }
    }

    /**
     * The entry with [id] on a tracker, and how it was [listed] when the user picked it; null for a new one, which is
     * put there [isPrivate]. [isChange]: the series is on another one there.
     */
    @Serializable
    data class Pick(
        val trackerId: Long,
        val id: String,
        val listed: Listed? = null,
        val hasFailed: Boolean = false,
        val isPrivate: Boolean = false,
        val isChange: Boolean = false,
    )

    companion object {
        private const val NOT_FOUND = 404
        private const val TOO_MANY_REQUESTS = 429

        val instance: AutoTracking by lazy { Injekt.get<Application>().metroGraph<AutoTrackingGraph>().autoTracking }
    }
}

@ContributesTo(AppScope::class)
interface AutoTrackingGraph {
    val autoTracking: AutoTracking
    val askTracking: AskTracking
}
