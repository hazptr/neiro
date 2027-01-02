package neiro.track

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.data.track.TrackerManager
import eu.kanade.tachiyomi.data.track.model.TrackSearch
import neiro.library.SeriesKey
import neiro.track.Wishes.LeftOut
import neiro.trackers.siteOf
import tachiyomi.domain.library.model.LibraryManga
import tachiyomi.domain.manga.interactor.GetLibraryManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaTracker
import tachiyomi.domain.track.model.Track
import tachiyomi.domain.track.repository.TrackRepository
import tachiyomi.source.local.isLocal
import kotlin.time.Instant

/**
 * Where a series may be put, of the trackers the user is logged in to, and its entry there. The source's id for a tracker
 * is the entry on it; MangaBaka may have those of the others ([Identity]).
 */
@Inject
@SingleIn(AppScope::class)
class TrackFinder(
    private val tracks: TrackRepository,
    private val trackerManager: TrackerManager,
    private val logins: Logins,
    private val wishes: Wishes,
    private val identity: Identity,
    private val hidden: HiddenFromSites,
    private val said: TrackingAnswers,
    private val getLibrary: GetLibraryManga,
) {
    /** The trackers series have to be put on, in their order in the settings. */
    fun own(): Map<MangaTracker, Tracker> =
        logins.own().mapNotNull { one -> trackerManager.get(one.id)?.let { one.site!! to it } }.toMap()

    /** The trackers [manga] isn't on. */
    suspend fun unlinked(manga: Manga): Map<MangaTracker, Tracker> = own().without(tracks.getTracksByMangaId(manga.id))

    private fun Map<MangaTracker, Tracker>.without(links: List<Track>): Map<MangaTracker, Tracker> {
        val taken = links.mapTo(HashSet()) { it.trackerId }
        return filterValues { it.id !in taken }
    }

    /** As [HiddenFromSites] says. */
    suspend fun isHidden(manga: Manga): Boolean = hidden.isHidden(manga)

    /**
     * Those of [unlinked] that [manga] may be put on right now, which all that isn't said on its own page goes by: none
     * while it is locked or in incognito, and with [isPrivate] or where it is to be so only those that can. Nor where the
     * user left it out, unless he says so [again][isAgain].
     */
    suspend fun open(manga: Manga, isAgain: Boolean = false, isPrivate: Boolean = false): Map<MangaTracker, Tracker> {
        if (!manga.favorite || isHidden(manga)) return emptyMap()
        val links = tracks.getTracksByMangaId(manga.id)
        val leftOut = wishes.leftOut(manga, isPrivate || links.any { it.private })
        return own().without(links).filterValues { tracker ->
            if (isAgain) !leftOut.isPrivate || tracker.supportsPrivateTracking else !leftOut.has(tracker)
        }
    }

    /** Whether the series [key], which isn't on any of [trackers], may be put on one. */
    fun isOpen(key: SeriesKey, trackers: Map<MangaTracker, Tracker>): Boolean =
        trackers.openTo(wishes.leftOut(key), isPrivate = false).isNotEmpty()

    /** What is added by itself to a private entry has to be private too. */
    private fun Map<MangaTracker, Tracker>.openTo(leftOut: LeftOut, isPrivate: Boolean): Map<MangaTracker, Tracker> =
        filterValues { !leftOut.has(it) && (!isPrivate || it.supportsPrivateTracking) }

    /**
     * The trackers [manga] is to be put on now, those it has or can get an id for: the ones the library is tracked on, where
     * it is sure that the entry is the series ([Proof.isSure]), or [isByHand], as the user said so for this series, all.
     * What MangaBaka adds to one with a private entry has to be private too.
     */
    suspend fun missing(manga: Manga, isByHand: Boolean = false): Map<MangaTracker, Tracker> {
        if (isByHand) return reachable(manga, wanted(manga), isByHand = true)
        val trackedOn = said.trackedOn()
        if (trackedOn.isEmpty()) return emptyMap()
        return reachable(manga, open(manga).filterValues { it.id in trackedOn }, isSure = true)
    }

    /** Those of [unlinked] that the user didn't leave [manga] out of. */
    suspend fun wanted(manga: Manga): Map<MangaTracker, Tracker> =
        unlinked(manga).openTo(wishes.leftOut(manga), isPrivate = false)

    /** The trackers [manga] isn't on yet, may be put on and has or can get an id for, whichever the library is tracked on. */
    suspend fun ready(manga: Manga): Map<MangaTracker, Tracker> = reachable(manga, open(manga))

    /** The trackers the ids of [manga] lead to though the user took it off or skipped it: none in incognito. */
    suspend fun readyAgain(manga: Manga): Map<MangaTracker, Tracker> =
        reachable(manga, open(manga, isAgain = true), isByHand = true)

    /** Those of [readyAgain] that the user left [manga] out of. */
    suspend fun leftOutOf(manga: Manga): Map<MangaTracker, Tracker> {
        val leftOut = wishes.leftOut(manga)
        return readyAgain(manga).filterValues { leftOut.has(it) }
    }

    /** The trackers the ids of [manga] lead to, also where the user took it off before. */
    suspend fun byIds(manga: Manga): List<Tracker> = reachable(manga, unlinked(manga), isByHand = true).values.toList()

    private suspend fun reachable(
        manga: Manga,
        trackers: Map<MangaTracker, Tracker>,
        isByHand: Boolean = false,
        isSure: Boolean = false,
    ): Map<MangaTracker, Tracker> {
        if (trackers.isEmpty()) return trackers
        val links = tracks.getTracksByMangaId(manga.id)
        val ids = identity.idsOf(manga, links)
        val reach = identity.reachOf(manga, ids, isHisWord = isByHand)
        return reachable(trackers, links, ids, reach.takeIf { !isSure || it.proof.isSure }, isByHand)
    }

    /**
     * Those of [trackers] that the [ids] lead to, by themselves or as far as they [reach]. Where the source names another
     * entry than the series is linked to, they lead somewhere only as the user said so himself.
     */
    private fun reachable(
        trackers: Map<MangaTracker, Tracker>,
        links: List<Track>,
        ids: SeriesIds,
        reach: Identity.Reach?,
        isByHand: Boolean,
    ): Map<MangaTracker, Tracker> {
        if (ids.areOfTwo && !isByHand) return emptyMap()
        val isPrivate = links.any { it.private }
        return trackers.filter { (site, tracker) ->
            site in ids.named ||
                (reach != null && site in reach.sites && (!isPrivate || tracker.supportsPrivateTracking))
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
        val reaches = identity.reaches()
        return shown(getLibrary.await().filter { isIn(it) && !it.manga.isLocal() }).mapNotNull { series ->
            val manga = series.manga
            val own = links[manga.id].orEmpty()
            val missing = trackers.without(own)
            if (missing.isEmpty()) return@mapNotNull null
            val open = missing.openTo(wishes.leftOut(manga), own.any { it.private })
            val ids = identity.idsOf(manga, own)
            val byIds = reachable(open, own, ids, reaches(manga, ids), isByHand = false)
            InLibrary(
                manga = manga,
                open = open,
                byIds = byIds,
                isLinked = own.any { siteOf(it.trackerId) != null },
                leftOut = leftOutAs(manga, own, byIds, trackers),
                lastRead = series.lastRead,
            )
        }
    }

    private suspend fun shown(series: List<LibraryManga>) = hidden.shown(series, { it.id }, { it.manga.source })

    /** How many of the series with [ids] are locked or in incognito. */
    suspend fun countHidden(ids: Set<Long>): Int {
        val series = getLibrary.await().filter { it.id in ids && !it.manga.isLocal() }
        return series.size - shown(series).size
    }

    /** Whether [manga] is on a tracker that doesn't link by itself. */
    suspend fun isTracked(manga: Manga): Boolean =
        tracks.getTracksByMangaId(manga.id).any { siteOf(it.trackerId) != null && loggedIn(it.trackerId) != null }

    /** The links of [manga] to trackers that don't link by themselves. */
    suspend fun links(manga: Manga): List<Track> =
        tracks.getTracksByMangaId(manga.id).filter { siteOf(it.trackerId) != null }

    /** Whether what is added to [manga] by itself has to be private: he said so, or an entry of it is. */
    suspend fun isPrivate(manga: Manga): Boolean = wishes.leftOut(manga).isPrivate || links(manga).any { it.private }

    suspend fun unlink(manga: Manga, trackerId: Long) = tracks.delete(manga.id, trackerId)

    fun loggedIn(trackerId: Long): Tracker? = trackerManager.get(trackerId)?.takeIf { logins.isIn(trackerId) }

    fun tracker(trackerId: Long): Tracker? = trackerManager.get(trackerId)

    fun nameOf(trackerId: Long): String = trackerManager.get(trackerId)?.name.orEmpty()

    /** The entry with [id] on [tracker], null when it has none. */
    suspend fun entry(tracker: Tracker, id: String): TrackSearch? {
        val site = siteOf(tracker.id)!!
        if (!EntryIds.isId(site, id)) return null
        return tracker.search(query(site, id)).firstOrNull()
            // Whatever else it found isn't what was asked for
            ?.takeIf {
                EntryIds.isWord(site) ||
                    id.toLongOrNull().let { asked -> asked == null || asked == it.remote_id }
            }
    }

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
        val leftOut = wishes.leftOut(manga)
        return when {
            links.any { siteOf(it.trackerId) != null } -> null
            leftOut.isEverywhere -> NotTracked.REMOVED
            byIds.isEmpty() && trackers.values.any { leftOut.names(it.id) } -> NotTracked.SKIPPED
            else -> null
        }
    }

    private companion object {
        /** What finds the entry with [id] in the search of [site]'s tracker. */
        fun query(site: MangaTracker, id: String): String =
            if (site == MangaTracker.AnimePlanet) "${AnimePlanetApi.BASE_URL}/manga/$id" else "id:$id"
    }
}

/** Whether the series may not go on [tracker]. */
internal fun LeftOut.has(tracker: Tracker): Boolean = has(tracker.id, tracker.supportsPrivateTracking)
