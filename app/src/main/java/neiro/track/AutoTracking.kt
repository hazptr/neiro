package neiro.track

import android.app.Application
import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.track.model.AutoTrackState
import eu.kanade.domain.track.model.toDbTrack
import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.tachiyomi.data.track.DeletableTracker
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.data.track.model.TrackSearch
import eu.kanade.tachiyomi.network.HttpException
import eu.kanade.tachiyomi.util.system.isOnline
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import logcat.LogPriority
import mihon.core.metro.AppCoroutineScope
import mihon.core.metro.metroGraph
import neiro.chapters.ReadPlace
import neiro.track.TrackFinder.LeftOut
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaTracker
import tachiyomi.domain.track.model.Track
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Links series to their entries on trackers without anyone waiting for it: what the user picked ([track]), series he
 * had tracked by the ids their source names ([trackByIds]), and, on the trackers he has the library tracked on
 * ([TrackingAnswers]), the started series of the library whose source names an id: those a scan is at ([LibraryScan]),
 * and later ones once read or once their source names another id. An entry already on the user's list stays as it is
 * ([ListEntry]). What he took off isn't put back, and what he didn't track himself is kept in [ScanStore].
 */
@Inject
@SingleIn(AppScope::class)
class AutoTracking(
    private val context: Context,
    @AppCoroutineScope private val appScope: CoroutineScope,
    private val getManga: GetManga,
    private val getChapters: GetChaptersByMangaId,
    private val trackPreferences: TrackPreferences,
    private val finder: TrackFinder,
    private val said: TrackingAnswers,
    private val matched: MatchedLinks,
    private val listEntry: ListEntry,
    private val store: ScanStore,
    private val choices: ReadyChoices,
    preferenceStore: PreferenceStore,
) {
    /** The series still to be put on trackers by their ids. */
    private val waiting = Held(
        preferenceStore.getObjectFromString(
            key = Preference.appStateKey("neiro_tracking_waiting"),
            defaultValue = emptyMap(),
            serializer = { Json.encodeToString(it) },
            deserializer = { older.decodeFromString<Map<Long, InLine>>(it) },
        ),
    )

    /** The series it was tried for and that aren't linked, by id: the user may track them. */
    internal val failed =
        Held(preferenceStore.getStringSet(Preference.appStateKey("neiro_auto_tracking_failed"), emptySet()))

    /** What the user picked and isn't linked yet, by series id. */
    private val picked = Held(
        preferenceStore.getObjectFromString(
            key = Preference.appStateKey("neiro_tracking_picked"),
            defaultValue = emptyMap(),
            serializer = { Json.encodeToString(it) },
            deserializer = { older.decodeFromString<Map<Long, List<Pick>>>(it) },
        ),
    )

    /**
     * The trackers the library is tracked on that turned out to be logged out, by their ids, and what the login was: with
     * another one it goes on.
     */
    private val loginsLost = Held(
        preferenceStore.getObjectFromString(
            key = Preference.appStateKey("neiro_tracking_logins_lost"),
            defaultValue = emptyMap(),
            serializer = { Json.encodeToString(it) },
            deserializer = { Json.decodeFromString<Map<Long, Int>>(it) },
        ),
    )

    /** The trackers that turned out to be logged out since [startsAnew], and the logins they didn't take. */
    private val loggedOut = ConcurrentHashMap<Long, Int>()

    /** What a tracker refused and the user was told of, as series and tracker. */
    private val told = HashSet<Pair<Long, Long>>()

    /** How often in a row nothing could be linked. */
    private val vain = preferenceStore.getInt(Preference.appStateKey("neiro_tracking_vain"), 0)

    // One that was replaced still finishes the entry it's at
    private val running = Mutex()

    /** Held while a link is made or taken away. */
    private val linking = Mutex()

    private val fills = MutableStateFlow<Map<Long, Fill>>(emptyMap())

    /** The series that got an id and are about to get in line. */
    private val newIds = MutableStateFlow<Set<Long>>(emptySet())

    /** The series whose pages are open. */
    private val visits = MutableStateFlow<Map<Long, Visit>>(emptyMap())

    @Volatile
    private var saved = TimeSource.Monotonic.markNow()

    /** Those of [awaitsLogin] the user logged in to again, each time. The library goes on there. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val renewed: Flow<Set<Long>> = loginsLost.changes().flatMapLatest { lost ->
        val logins = lost.keys.mapNotNull(finder::tracker).flatMap {
            listOf(trackPreferences.trackPassword(it).changes(), trackPreferences.trackToken(it).changes())
        }
        combine(logins) { lost.filter { (id, login) -> finder.loggedIn(id) != null && loginOf(id) != login }.keys }
    }.filter { it.isNotEmpty() }.onEach { trackers ->
        waitsNoMore(trackers)
        picked.get().keys.forEach { id -> retryPicks(id) { it.isKept && it.needsLogin && it.trackerId in trackers } }
    }

    /** Tells the login of the tracker with [id] from another, 0 without one. */
    private fun loginOf(id: Long): Int {
        val tracker = finder.loggedIn(id) ?: return 0
        return (trackPreferences.trackPassword(tracker).get() to trackPreferences.trackToken(tracker).get()).hashCode()
    }

    /**
     * Tells the account the user has on [tracker] from another, also once he logged in to it anew; null when it isn't
     * known.
     */
    private fun accountOf(tracker: Tracker): Int? {
        // Some trackers have the same for all users
        val name = trackPreferences.trackUsername(tracker).get().takeIf { it != NO_NAME }
            ?: trackPreferences.trackDisplayUsername(tracker).get()
        return name.ifEmpty { null }?.hashCode()
    }

    /** With the accounts the user has now: those these are for. */
    private fun List<Pick>.withAccounts(): List<Pick> =
        map { pick -> pick.copy(account = finder.tracker(pick.trackerId)?.let(::accountOf)) }

    private fun changeLost(to: (Map<Long, Int>) -> Map<Long, Int>) =
        synchronized(loginsLost) { loginsLost.set(to(loginsLost.get())) }

    /** The library doesn't wait for a login on [trackers]. */
    internal fun waitsNoMore(trackers: Set<Long>) = changeLost { it - trackers }

    /** The trackers the library waits for a login on, by their ids. */
    val awaitsLogin: Flow<Set<Long>> get() = loginsLost.changes().map { it.keys }

    // The library

    /** [count] series of the library, and the [first] of them, those read last. */
    data class Found(val count: Int, val first: List<Manga>)

    /** The started series of the library that would go on [trackers], or more of them, with the other answer as it is. */
    suspend fun countLibrary(trackers: Collection<Long>): Found {
        val on = finder.own().filterValues { it.id in trackers }
        val found = finder.library(on).filter { it.byIds.isNotEmpty() }
        return Found(found.size, found.sortedByDescending { it.lastRead }.take(SHOWN).map { it.manga })
    }

    /** Whether more series of the library follow as they are read. */
    val followsReading: Boolean get() = trackPreferences.autoUpdateTrack.get()

    // What brings a series in line

    /** The series [mangaId] was added to the library. */
    fun onAdded(mangaId: Long) {
        appScope.launch { consider(mangaId) }
    }

    /** The source of the series [mangaId] names an id it didn't before. Those of a library update go together. */
    fun onNewId(mangaId: Long) {
        if (said.trackedOn().isEmpty()) return
        val isFirst = newIds.getAndUpdate { it + mangaId }.isEmpty()
        if (!isFirst) return
        appScope.launch {
            delay(TOGETHER)
            lineUpNew()
        }
    }

    /** Puts those of [onNewId] in line now: whoever found them is done, and the app may be closed. */
    suspend fun lineUpNew() {
        // Those of a scan have their turn there
        val new = newIds.getAndUpdate { emptySet() }.filterNot { store.isOpen(it) }
        lineUp(new.mapNotNull { id -> lineOf(id)?.let { id to it } }.toMap())
    }

    /** A chapter of the series [mangaId] was read, outside incognito mode. */
    fun onRead(mangaId: Long) {
        if (trackPreferences.autoUpdateTrack.get()) appScope.launch { consider(mangaId, isRead = true) }
    }

    /** Chapters of the series [mangaIds] were marked as read. */
    fun onMarkedRead(mangaIds: Set<Long>) {
        if (trackPreferences.autoUpdateTrackOnMarkRead.get() != AutoTrackState.ALWAYS) return
        appScope.launch { mangaIds.forEach { consider(it, isRead = true) } }
    }

    /** The user unlinked the series [mangaId] from a tracker. Off the last one, it isn't tracked by itself any more. */
    fun onUnlinked(mangaId: Long, trackerId: Long) {
        // One that links by itself says nothing of the others
        if (TrackFinder.trackerOf(trackerId) == null) return
        appScope.launch {
            val manga = getManga.await(mangaId) ?: return@launch
            matched.remove(manga, setOf(trackerId))
            store.forget(mangaId, setOf(trackerId))
            if (finder.links(manga).any { it.trackerId != trackerId }) {
                finder.leaveOut(manga, setOf(trackerId))
            } else {
                leaveOutEverywhere(manga)
            }
        }
    }

    /**
     * [current] was migrated to [target], and what waits for it goes along; if it left the library it's dropped there.
     * [target] is [linked] on trackers and kept off others ([leftOut], as the two are now). With [ownLeftOut], what it was
     * kept off before, it keeps its own: nothing goes to a tracker it is on, has a pick for or was kept off.
     */
    fun onMigrated(
        current: Manga,
        target: Manga,
        linked: Set<Long> = emptySet(),
        leftOut: LeftOut = LeftOut(),
        ownLeftOut: LeftOut? = null,
    ) {
        fun LeftOut.has(trackerId: Long) = finder.tracker(trackerId)?.let { it in this } == true
        val open = picked.get()[target.id].orEmpty().filterNot { it.hasFailed }.mapTo(HashSet()) { it.trackerId }
        val picks = picked.get()[current.id].orEmpty().filterNot { pick ->
            val id = pick.trackerId
            // One that was refused replaces none that wasn't
            if (ownLeftOut == null) pick.hasFailed && id in open else id in linked || id in open || ownLeftOut.has(id)
        }
        val line = waiting.get()[current.id]
        if (picks.isNotEmpty() || leftOut.isPrivate) {
            change(target.id) { own ->
                val all = own.replacedBy(picks)
                if (leftOut.isPrivate) all.privately() else all
            }
        }
        if (line != null) {
            val named = finder.named(target).keys
            val expected = line.expected.filter {
                TrackFinder.trackerOf(it) in named && it !in linked && !leftOut.has(it)
            }
            lineUp(mapOf(target.id to line.copy(expected = expected)))
        } else if (picks.isNotEmpty()) {
            AutoTrackingWorker.start(context)
        }
    }

    /** What was picked for the series [mangaId], until it is linked. */
    fun picks(mangaId: Long): Flow<List<Pick>> = picked.changes().map { it[mangaId].orEmpty() }.distinctUntilChanged()

    /** All that was picked, by series id, until it is linked. */
    internal val allPicks: Flow<Map<Long, List<Pick>>> get() = picked.changes()

    /** The trackers the user picked an entry on for the series [mangaId], until it is linked there. */
    internal fun pickedOn(mangaId: Long): Set<Long> =
        picked.get()[mangaId].orEmpty().filterNot { it.hasFailed }.mapTo(HashSet()) { it.trackerId }

    /** What the series [mangaId] is about to be linked to: what was picked, and the entries its source names. */
    fun pending(mangaId: Long): Flow<List<Pick>> = combine(picks(mangaId), inLine(mangaId)) { picks, line ->
        val open = picks.filterNot { it.hasFailed }
        open +
            line?.expected.orEmpty().filter { id ->
                open.none { it.trackerId == id }
            }.map { Pick(it, "", isPrivate = line!!.isPrivate) }
    }.distinctUntilChanged()

    internal suspend fun pendingNow(mangaId: Long): List<Pick> = pending(mangaId).first()

    /** Whether the series [mangaId] is being put on trackers by its ids. */
    fun isInLine(mangaId: Long): Flow<Boolean> = inLine(mangaId).map { it != null }.distinctUntilChanged()

    /** The series that are being put on trackers, or wait for it, by their ids. */
    val atWork: Flow<Set<Long>> = combine(waiting.changes(), picked.changes()) { line, picks ->
        line.keys + picks.filterValues { all -> all.any { !it.hasFailed } }.keys
    }.distinctUntilChanged()

    private fun inLine(mangaId: Long): Flow<InLine?> = waiting.changes().map { it[mangaId] }.distinctUntilChanged()

    /** What the catalog is asked for the series [mangaId], or was last while its page is open. */
    fun fill(mangaId: Long): Flow<Fill?> = fills.map { it[mangaId] }.distinctUntilChanged()

    /** Links the series [mangaId] to [picks], as soon as there is a connection. */
    fun track(mangaId: Long, picks: List<Pick>) {
        if (picks.any { it.isChange }) onVisit(mangaId) { it.copy(made = null) }
        choices.settled(listOf(mangaId))
        change(mangaId) { it.replacedBy(picks.withAccounts()) }
        AutoTrackingWorker.start(context)
    }

    /** Links many series to what was picked for each, after what the user picks on their pages. */
    fun trackAll(picks: Map<Long, List<Pick>>) {
        if (picks.isEmpty()) return
        choices.settled(picks.keys)
        synchronized(picked) {
            val all = picked.get()
            picked.set(all + picks.mapValues { (id, those) -> all[id].orEmpty().replacedBy(those.withAccounts()) })
        }
        AutoTrackingWorker.start(context)
    }

    /** Those of these that can be private, and as such. */
    private fun List<Pick>.privately(): List<Pick> =
        filter { finder.tracker(it.trackerId)?.supportsPrivateTracking == true }.map { it.copy(isPrivate = true) }

    private fun List<Pick>.replacedBy(picks: List<Pick>): List<Pick> {
        val (replaced, others) = partition { old -> picks.any { it.trackerId == old.trackerId } }
        // One not linked yet stays as private as one that is
        val private = replaced.filter { it.isPrivate && !it.hasFailed }.map { it.trackerId }
        return others + picks.map { if (it.trackerId in private) it.copy(isPrivate = true) else it }
    }

    /**
     * The user had [manga] tracked wherever its ids lead, its source's and those of what he linked. With [isEverywhere]
     * also where he took it off before. [isPrivate]: only where entries can be private, and as such. Or [only] on the
     * trackers with these ids, whether he took it off there or not.
     */
    suspend fun trackByIds(
        manga: Manga,
        isEverywhere: Boolean = true,
        isPrivate: Boolean = false,
        only: Set<Long>? = null,
    ) {
        if (isEverywhere) finder.letIn(manga, only)
        choices.settled(listOf(manga.id))
        if (isPrivate) finder.keepPrivate(manga)
        val line = InLine(
            expected = emptyList(),
            isByHand = true,
            isInLibrary = manga.favorite,
            isPrivate = isPrivate,
            only = only,
            isThoughHidden = finder.isHidden(manga),
            accounts = finder.own().values.mapNotNull { one -> accountOf(one)?.let { one.id to it } }.toMap(),
        )
        lineUp(mapOf(manga.id to line.copy(expected = namedOf(manga, missing(manga, line)))))
    }

    /** Tries once more what couldn't be linked of what was picked for the series [mangaId], or [those] of it. */
    internal fun retryPicks(mangaId: Long, those: (Pick) -> Boolean = { true }) {
        if (picked.get()[mangaId].orEmpty().none { it.hasFailed && those(it) }) return
        change(mangaId) { all -> all.map { if (it.hasFailed && those(it)) it.anew() else it } }
        AutoTrackingWorker.start(context)
    }

    /** The user was told what of the series [mangaId] didn't get linked. */
    fun forgetFailed(mangaId: Long) = change(mangaId) { all -> all.filterNot { it.hasFailed } }

    private fun change(mangaId: Long, to: (List<Pick>) -> List<Pick>) = synchronized(picked) {
        val all = picked.get()
        val now = to(all[mangaId].orEmpty())
        picked.set(if (now.isEmpty()) all - mangaId else all + (mangaId to now))
    }

    /** Puts the series [mangaId] in line if there is a tracker it is to be on and isn't yet. [isRead]: he read of it. */
    internal suspend fun consider(mangaId: Long, isRead: Boolean = false) {
        lineOf(mangaId, isRead)?.let { lineUp(mapOf(mangaId to it)) }
    }

    private suspend fun lineOf(mangaId: Long, isRead: Boolean = false): InLine? {
        val manga = getManga.await(mangaId) ?: return null
        val line = InLine(emptyList(), isInLibrary = true, on = loggedInOf(said.trackedOn()), isRead = isRead)
        val missing = missing(manga, line).ifEmpty { return null }
        return line.copy(expected = namedOf(manga, missing))
    }

    private fun lineUp(lines: Map<Long, InLine>) {
        if (lines.isEmpty()) return
        synchronized(waiting) {
            val all = waiting.get()
            waiting.set(all + lines.mapValues { (id, line) -> line.with(all[id]) })
        }
        AutoTrackingWorker.start(context)
    }

    private fun loggedInOf(trackers: Set<Long>): List<Long> = trackers.filter { finder.loggedIn(it) != null }

    /** Those of [trackers] that the source of [manga] names an entry on. */
    private suspend fun namedOf(manga: Manga, trackers: Map<MangaTracker, Tracker>): List<Long> {
        val named = finder.sourceIds(manga).keys
        return trackers.filterKeys { it in named }.map { it.value.id }
    }

    /** The trackers [manga] is to be put on as [line] says; by itself on none while that [is left to him][isLeftToHim]. */
    private suspend fun missing(manga: Manga, line: InLine): Map<MangaTracker, Tracker> {
        if (line.isByHand) {
            val to = wanted(manga, line)
            return if (to.isEmpty()) to else finder.missing(manga, isByHand = true).filterKeys { it in to }
        }
        if (said.trackedOn().isEmpty() || isLeftToHim(manga.id, line)) return emptyMap()
        if (getChapters.await(manga.id).none { it.read }) return emptyMap()
        val not = pickedOn(manga.id) + turnedOff(manga.id)
        return finder.missing(manga).filterValues { it.id !in not }
    }

    /** The trackers [manga] may still go on as he had it tracked with [line]: he may have it in incognito since. */
    private suspend fun wanted(manga: Manga, line: InLine): Map<MangaTracker, Tracker> {
        if (!line.isThoughHidden && finder.isHidden(manga)) return emptyMap()
        return finder.wanted(manga).filterValues { tracker ->
            val account = line.accounts[tracker.id]
            (line.only == null || tracker.id in line.only) && (account == null || account == accountOf(tracker))
        }
    }

    /**
     * Whether the series [mangaId] waits for the user to pick it, or he unticked it. One that is ready is tracked once he
     * [read][InLine.isRead] of it, as any other.
     */
    private suspend fun isLeftToHim(mangaId: Long, line: InLine): Boolean {
        val (ticks, _, isLost) = choices.now.value
        val isTicked = ticks[mangaId] ?: !(isLost && store.wasOffered(mangaId))
        return !isTicked || if (line.isRead) store.isComing(mangaId) else store.isAwaited(mangaId)
    }

    /** The trackers the user turned off for what is ready, if the series [mangaId] was that. */
    private suspend fun turnedOff(mangaId: Long): Set<Long> =
        choices.now.value.to.off.ifEmpty { null }?.takeIf { store.wasOffered(mangaId) }.orEmpty()

    /**
     * Whether [manga] may still go on [tracker], as [line] says: the user may have unticked that, taken the series off,
     * picked its entry there or asked to pick it since.
     */
    private suspend fun isStillWanted(manga: Manga, tracker: Tracker, line: InLine): Boolean = if (line.isByHand) {
        tracker in wanted(manga, line).values
    } else {
        tracker.id in said.trackedOn() && tracker.id !in pickedOn(manga.id) + turnedOff(manga.id) &&
            tracker in finder.open(manga).values && !isLeftToHim(manga.id, line)
    }

    // The work

    enum class Outcome {
        DONE,

        /** Some of it has to be tried again. */
        LATER,

        /** It goes on, but took as long as it may at a time. */
        MORE,

        /** It was tried in vain too often. */
        FAILED,
    }

    /** Each tracker is asked again, also those that turned out to be logged out. */
    internal fun startsAnew() = loggedOut.clear()

    /** Goes through what was picked and the series in line: first what the user is waiting for. */
    suspend fun run(longest: Duration = LONGEST): Outcome = running.withLock {
        val began = TimeSource.Monotonic.markNow()
        val tried = HashSet<Any>()
        startsAnew()
        var hasLinked = false
        var isLong = false
        var isRefused = false
        try {
            while (true) {
                // Hundreds may have been picked at once from a scan
                for ((id, picks) in picked.get().entries.sortedBy { (_, picks) -> picks.all { it.isKept } }) {
                    isLong = tried.isNotEmpty() && began.elapsedNow() > longest
                    if (isLong) break
                    for (pick in picks) {
                        if (pick.hasFailed || !tried.add(id to pick)) continue
                        if (link(id, pick)) hasLinked = true
                    }
                }
                if (isLong) break
                val open = picked.get().filterValues { picks -> picks.any { !it.hasFailed } }.keys
                val (id, line) = waiting.get().entries.filter { it.key !in tried && it.key !in open }
                    .minByOrNull { (_, line) -> !line.isByHand } ?: break
                if (tried.isNotEmpty() && began.elapsedNow() > longest) {
                    isLong = true
                    break
                }
                tried += id
                if (goOn(id, line)) hasLinked = true
                saveNowAndThen()
            }
        } catch (e: HttpException) {
            // Too many requests: whatever is left would only add to them
            logcat(LogPriority.WARN, e) { "Tracking put off" }
            isRefused = true
        } finally {
            save()
        }
        val isDone = waiting.get().isEmpty() && picked.get().values.flatten().all { it.hasFailed }
        when {
            isDone || hasLinked || !context.isOnline() -> vain.set(0)
            !isRefused -> vain.set(vain.get() + 1)
        }
        when {
            isDone -> Outcome.DONE

            // The next would begin with the same ones
            isLong && hasLinked -> Outcome.MORE

            vain.get() < TRIES -> Outcome.LATER

            else -> {
                giveUp()
                Outcome.FAILED
            }
        }
    }

    /** How long the next run has to wait, as MangaBaka wants to be left alone. */
    val restsFor: Duration get() = finder.catalogRestsFor

    /** Stores what [run] and [follow] came to: until then it is only in memory, and would be gone through again. */
    internal fun save() = synchronized(waiting) {
        waiting.save()
        failed.save()
        finder.saveAnswers()
        saved = TimeSource.Monotonic.markNow()
    }

    private fun saveNowAndThen() {
        if (saved.elapsedNow() > SAVED_EVERY) save()
    }

    /** What still isn't linked waits for the next chapter read; what was picked won't be tried again. */
    private fun giveUp() {
        vain.set(0)
        picked.get().keys.forEach { id -> change(id) { all -> all.map { it.copy(hasFailed = true) } } }
        synchronized(waiting) {
            failed.set(failed.get() + waiting.get().keys.map { "$it" })
            save()
        }
    }

    /** Returns whether the series [mangaId] is done with. */
    private suspend fun goOn(mangaId: Long, line: InLine): Boolean {
        val manga = getManga.await(mangaId)?.takeIf { it.favorite || !line.isInLibrary }
        try {
            val followed = manga?.let { follow(it, line, isWanted = { mangaId in waiting.get() }) }
            if (followed?.isDone == false) return false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is HttpException && e.code == TOO_MANY_REQUESTS) throw e
            logcat(LogPriority.WARN, e) { "Tracking a series put off" }
            return false
        }
        leaveLine(mangaId)
        return true
    }

    /**
     * How a series stands now with each tracker it was to be on, by their ids, and what those said that [refused] it. It
     * [isDone] unless one has to be asked again.
     */
    class Followed(val on: Map<Long, OnTracker>, val refused: Map<Long, String?>) {
        val isDone: Boolean get() = OnTracker.UNREACHED !in on.values
    }

    /**
     * Puts [manga] on the trackers the library is tracked on, as its turn in a scan came. [asks] is told who is asked, null
     * for MangaBaka. Throws when that one gives no answer, or anyone had too many requests.
     */
    internal suspend fun follow(manga: Manga, asks: (Tracker?) -> Unit): Followed {
        val line = InLine(emptyList(), isInLibrary = true, on = loggedInOf(said.trackedOn()))
        val followed = follow(manga, line, isWanted = { true }, asks)
        saveNowAndThen()
        return followed
    }

    private suspend fun follow(
        manga: Manga,
        given: InLine,
        isWanted: () -> Boolean,
        asks: (Tracker?) -> Unit = {},
    ): Followed {
        // What he wants private of what is ready is that however it comes about
        val isPrivate =
            given.isPrivate || (!given.isByHand && choices.now.value.to.isPrivate && store.wasOffered(manga.id))
        val line = given.copy(isPrivate = isPrivate)
        val followed = track(manga, line, { isWanted() && isStillWanted(manga, it, line) }, asks)
        if (!followed.isDone) return followed
        // One that isn't to be tracked any more, as in incognito, hasn't failed
        val hasFailed = !finder.isTracked(manga) && missing(manga, line).isNotEmpty()
        synchronized(waiting) {
            failed.hold(if (hasFailed) failed.get() + "${manga.id}" else failed.get() - "${manga.id}")
        }
        finder.forgetAnswer(manga)
        val lost = line.on.filter { it in loggedOut.keys || finder.loggedIn(it) == null }
        if (lost.isNotEmpty()) changeLost { now -> lost.associateWith { loggedOut[it] ?: 0 } + now }
        return followed
    }

    private fun leaveLine(mangaId: Long) = synchronized(waiting) { waiting.hold(waiting.get() - mangaId) }

    /**
     * An entry that is on one of his lists is linked as it is. Whether
     * the new ones are private is decided once for all, when each list that may have a private one was read. Nothing waits
     * for a tracker that he is logged out of.
     */
    private suspend fun track(
        manga: Manga,
        line: InLine,
        isWanted: suspend (Tracker) -> Boolean,
        asks: (Tracker?) -> Unit,
    ): Followed {
        val missing = missing(manga, line)
        val named = finder.sourceIds(manga)
        val states = missing.values.associateTo(HashMap()) { it.id to OnTracker.MISSING }
        val refused = HashMap<Long, String?>()
        val unread = missing.filterValues { it.supportsPrivateTracking }.keys.toMutableSet()
        val new = ArrayList<New>()

        suspend fun ask(tracker: Tracker, pick: Pick, block: suspend () -> Link): Link {
            asks(tracker)
            val link = answerOf(tracker, block)
            val state = when (link) {
                Link.Made -> OnTracker.TRACKED
                Link.None -> OnTracker.MISSING
                Link.Unwanted -> null
                Link.Later -> OnTracker.UNREACHED
                Link.Refused(Refusal.LoggedOut) -> OnTracker.LOGGED_OUT
                is Link.Refused -> OnTracker.REFUSED
            }
            if (state == null) states -= tracker.id else states[tracker.id] = state
            if (link is Link.Refused) {
                refused[tracker.id] = (link.why as? Refusal.No)?.words
                tell(manga.id, pick, link.why, line.isByHand)
            }
            return link
        }

        suspend fun read(site: MangaTracker, tracker: Tracker, id: String, isMatched: Boolean) {
            // Each of the library's would only be told the same
            if (!line.isByHand && tracker.id in loggedOut.keys) {
                unread -= site
                states[tracker.id] = OnTracker.LOGGED_OUT
                return
            }
            val pick = Pick(
                trackerId = tracker.id,
                id = id,
                isPrivate = line.isPrivate,
                isMatched = isMatched,
                account = accountOf(tracker),
            )
            val link = ask(tracker, pick) {
                val entry = finder.entry(tracker, id) ?: return@ask Link.None
                if (ListEntry.readList(tracker, entry)) {
                    return@ask link(tracker, pick, entry, manga.id, line.isByHand, {
                        isWanted(tracker)
                    }, isListed = true)
                }
                new += New(tracker, pick, entry)
                Link.None
            }
            // The next login may be long in coming, or never
            val isThrough = link == Link.Made || link == Link.None || link == Link.Unwanted
            if (isThrough || link == Link.Refused(Refusal.LoggedOut)) unread -= site
        }

        suspend fun add() {
            val isPrivate = line.isPrivate || finder.isPrivate(manga)
            for (it in new.toList()) {
                // Where he said so himself it goes in any case
                val isPicked = line.isByHand && !line.isPrivate && !it.pick.isMatched
                if (!isPicked && !isPrivate && unread.isNotEmpty()) continue
                new -= it
                if (!isPicked && isPrivate && !it.tracker.supportsPrivateTracking) {
                    states -= it.tracker.id
                    continue
                }
                val pick = it.pick.copy(isPrivate = isPrivate && it.tracker.supportsPrivateTracking)
                val _ = ask(it.tracker, pick) {
                    link(it.tracker, pick, it.entry, manga.id, line.isByHand, {
                        isWanted(it.tracker)
                    }, isListed = false)
                }
            }
        }

        for ((site, tracker) in missing) {
            named[site]?.let { read(site, tracker, it, isMatched = false) }
        }
        // What needs nobody else doesn't wait for the catalog
        add()
        val others = missing - named.keys
        val unnamed = others.keys + unread - named.keys

        // What isn't added waits for a list that couldn't be read
        fun followed() = Followed(states + new.associate { it.tracker.id to OnTracker.UNREACHED }, refused)
        if (unnamed.isEmpty()) return followed()
        fills.update { it + (manga.id to Fill(isAsking = true)) }
        var end: Fill? = null
        try {
            asks(null)
            val ids = finder.ids(manga, unnamed, byLinked = line.isByHand)
            unread.retainAll(ids.keys)
            for ((site, tracker) in others) {
                ids[site]?.let { read(site, tracker, it, isMatched = true) }
            }
            add()
            val linked = finder.links(manga).map { it.trackerId }
            if (followed().isDone) end = Fill(isAsking = false, others.values.map { it.id }.filter { it in linked })
        } finally {
            // What came of it matters only to an open page
            val said = end?.takeIf { manga.id in visits.value }
            fills.update { if (said != null) it + (manga.id to said) else it - manga.id }
        }
        return followed()
    }

    /** An [entry] a tracker has for [pick] and that isn't on the user's list there. */
    private class New(val tracker: Tracker, val pick: Pick, val entry: TrackSearch)

    private suspend fun link(mangaId: Long, pick: Pick): Boolean {
        val tracker = finder.loggedIn(pick.trackerId)
        val manga = getManga.await(mangaId)?.takeIf { it.favorite || !pick.isInLibrary }
        var barred: Barred? = null
        val link = when {
            // Nothing to link any more
            manga == null -> Link.Made

            tracker == null -> Link.Refused(Refusal.LoggedOut)

            else -> {
                barred = barred(manga, tracker, pick)
                if (barred != null) {
                    Link.Unwanted
                } else {
                    answerOf(tracker) {
                        val entry = finder.entry(tracker, pick.id) ?: return@answerOf Link.None
                        // He may want it private since
                        val isPrivate = pick.isPrivate || (pick.isKept && finder.isPrivate(manga))
                        link(tracker, pick.copy(isPrivate = isPrivate), entry, mangaId, isByHand = true, {
                            barred = barred(manga, tracker, pick)
                            barred == null && pick in picked.get()[mangaId].orEmpty()
                        })
                    }
                }
            }
        }
        if (pick.isKept && (barred == Barred.ACCOUNT || barred == Barred.HIDDEN)) {
            store.offer(mangaId, pick.trackerId, Clock.System.now().toEpochMilliseconds())
        }
        val failed = when (link) {
            Link.Later -> return false

            Link.Made -> null

            // On its page he is told
            Link.Unwanted -> pick.copy(hasFailed = true).takeIf { barred == Barred.HIDDEN && !pick.isKept }

            Link.None -> pick.copy(hasFailed = true)

            is Link.Refused -> pick.refusedFor(link.why)
        }
        if (pick.isKept && failed?.needsLogin == true) {
            changeLost { mapOf(pick.trackerId to (loggedOut[pick.trackerId] ?: 0)) + it }
        }
        change(mangaId) { all -> all.mapNotNull { if (it == pick) failed else it } }
        return true
    }

    /** What came between since the user picked an entry. */
    private enum class Barred {
        /** He is somebody else on the tracker by now: on that list only what he says again. */
        ACCOUNT,

        /** The series is locked or in incognito by now. */
        HIDDEN,

        /** He left it out there, tracked it himself, or has it private where that can't be. */
        SETTLED,
    }

    /** Why [pick] isn't to go on [tracker] any more, null if it is. One of Ready or Check goes only where [manga] is open. */
    private suspend fun barred(manga: Manga, tracker: Tracker, pick: Pick): Barred? = when {
        pick.account != null && pick.account != accountOf(tracker) -> Barred.ACCOUNT
        !pick.isThoughHidden && finder.isHidden(manga) -> Barred.HIDDEN
        pick.isKept && tracker !in finder.open(manga, isPrivate = pick.isPrivate).values -> Barred.SETTLED
        else -> null
    }

    /**
     * Has the page of the series [mangaId] say [why] a tracker wouldn't take [pick], which came from the series' ids: when
     * the user [asked][isByHand] for it, and once to one who is there.
     */
    private fun tell(mangaId: Long, pick: Pick, why: Refusal, isByHand: Boolean) {
        val isNew = told.add(mangaId to pick.trackerId)
        if (!isByHand && (!isNew || mangaId !in visits.value)) return
        change(mangaId) { all -> all.filterNot { it.trackerId == pick.trackerId } + pick.refusedFor(why) }
    }

    /** What came of an entry that was to be linked. */
    private sealed interface Link {
        data object Made : Link

        /** There is none, on his list yet or at all. */
        data object None : Link

        /** It isn't to be linked any more. */
        data object Unwanted : Link

        /** It has to be tried again. */
        data object Later : Link
        data class Refused(val why: Refusal) : Link
    }

    /**
     * Links [entry], what [tracker] has for [pick], if it still [isWanted]. What the user didn't do himself, or was left to
     * him by a scan, can be undone later too ([undoTracked]). [isListed] as in [ListEntry.link].
     */
    private suspend fun link(
        tracker: Tracker,
        pick: Pick,
        entry: TrackSearch,
        mangaId: Long,
        isByHand: Boolean,
        isWanted: suspend () -> Boolean,
        isListed: Boolean? = null,
    ): Link = linking.withLock {
        if (!isWanted()) return@withLock Link.Unwanted
        withContext(NonCancellable) {
            // One on the list stays as it is there
            if (isListed != true) entry.private = pick.isPrivate
            val isKept = !isByHand || pick.isKept || store.isLeftToUser(mangaId, tracker.id)
            val place = placeOf(mangaId)
            val account = accountOf(tracker)
            val isNew = listEntry.link(tracker, entry, mangaId, pick.isChange, isListed) ?: return@withContext
            if (pick.isMatched) getManga.await(mangaId)?.let { matched.add(it, tracker.id, entry.remote_id) }
            val now = Clock.System.now()
            val made = ScanStore.Made(
                trackerId = tracker.id,
                remoteId = entry.remote_id,
                basis = if (pick.isMatched) Basis.MANGABAKA else Basis.SOURCE,
                account = account,
                added = if (isNew) Added.of(entry, place, now) else null,
            )
            if (isKept) {
                store.add(mangaId, made, now.toEpochMilliseconds())
            } else {
                // One there was before isn't this
                store.forget(mangaId, setOf(tracker.id))
            }
            onVisit(mangaId) { it.copy(made = it.made?.plus(made)) }
        }
        Link.Made
    }

    /** How far the user has read the series [mangaId] here. */
    private suspend fun placeOf(mangaId: Long): Double = ReadPlace.of(getChapters.await(mangaId))

    /** What came of [block], which asks [tracker]. */
    private suspend fun answerOf(tracker: Tracker, block: suspend () -> Link): Link {
        val login = loginOf(tracker.id)
        return try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Mihon's trackers throw errors too, for a status they don't know
            logcat(LogPriority.WARN, e) { "${tracker.name}: linking failed" }
            if (e is HttpException && e.code == TOO_MANY_REQUESTS) throw e
            val why = Refusal.of(tracker, e)
            if (why == Refusal.LoggedOut) loggedOut[tracker.id] = login
            when {
                e is HttpException && e.code == NOT_FOUND -> Link.None
                why != null -> Link.Refused(why)
                else -> Link.Later
            }
        }
    }

    // Taking it back

    /** What is linked for the series [mangaId] from now on can be undone, until [close] for each time it was opened. */
    fun open(mangaId: Long) = visits.update { all ->
        val now = all[mangaId]
        all + (mangaId to (now?.copy(pages = now.pages + 1) ?: Visit()))
    }

    fun close(mangaId: Long) {
        val left = visits.updateAndGet { all ->
            val now = all[mangaId] ?: return@updateAndGet all
            if (now.pages > 1) all + (mangaId to now.copy(pages = now.pages - 1)) else all - mangaId
        }
        if (mangaId in left) return
        fills.update { all -> if (all[mangaId]?.isAsking == false) all - mangaId else all }
    }

    private fun onVisit(mangaId: Long, change: (Visit) -> Visit) =
        visits.update { all -> all[mangaId]?.let { all + (mangaId to change(it)) } ?: all }

    /**
     * Whether something was linked for the series [mangaId] since its page is open, or is about to be. Not once it was
     * put on another entry: taking that back would leave neither.
     */
    fun canUndo(mangaId: Long): Flow<Boolean> = combine(visits, pending(mangaId)) { visits, pending ->
        val made = visits[mangaId]?.made
        made != null && pending.none { it.isChange } && (made.isNotEmpty() || pending.isNotEmpty())
    }.distinctUntilChanged()

    /**
     * Takes back what was linked for [manga] since its page is open, as [takeBack], and what is about to be.
     */
    suspend fun undo(manga: Manga): List<Long> {
        // Those MangaBaka is still asked for have no pick
        val asked = waiting.get()[manga.id]?.let { missing(manga, it) }.orEmpty().values.map { it.id }
        val pending = pendingNow(manga.id).map { it.trackerId } + asked
        return withoutLinking(manga.id) {
            val left = takeBack(manga, visits.value[manga.id]?.made.orEmpty(), pending)
            onVisit(manga.id) { it.copy(made = it.made?.let { emptyList() }) }
            left
        }
    }

    /**
     * Takes back what the series [mangaId] was linked to without the user having tracked it, as [takeBack], for as long as
     * [ScanStore] has it.
     */
    suspend fun undoTracked(mangaId: Long): List<Long> {
        val manga = getManga.await(mangaId) ?: return emptyList()
        val pending = pendingNow(mangaId).map { it.trackerId }
        return withoutLinking(mangaId) {
            val left = takeBack(manga, store.made(mangaId), pending)
            store.undone(mangaId)
            left
        }
    }

    /**
     * Takes back the links of [manga] that were [made]. An entry that was put on the user's list then goes from there too,
     * unless he read on or changed it since, or has another account by now; one that was there stays as it is. It isn't
     * tracked there by itself again, nor on the trackers [pending]. Returns the trackers whose lists keep an entry put
     * there, by their ids: for that, or as there was no answer.
     */
    private suspend fun takeBack(
        manga: Manga,
        made: List<ScanStore.Made>,
        pending: List<Long> = emptyList(),
    ): List<Long> {
        // The last for one that was linked twice. Not one that was put there since
        fun madeOf(link: Track) = made.findLast { it.trackerId == link.trackerId && it.remoteId == link.remoteId }
        val gone = leaveOutThose(manga, pending) { madeOf(it) != null }
        return unlink(manga, gone) { link ->
            val (account, added) = madeOf(link)!!.let { it.account to it.added }
            added == null || onList(link) { tracker ->
                val entry = link.toDbTrack()
                when {
                    accountOf(tracker) != account -> false

                    !ListEntry.readList(tracker, entry) -> true

                    !added.isUntouched(entry, placeOf(link.mangaId)) -> false

                    else -> {
                        (tracker as DeletableTracker).delete(link)
                        true
                    }
                }
            }
        }
    }

    private suspend fun leaveOutEverywhere(manga: Manga) {
        finder.leaveOutEverywhere(manga)
        store.keptOff(manga.id, trackers = null, NotTracked.REMOVED)
    }

    /** The user doesn't want [manga] on [trackers]: it is never put there by itself. */
    suspend fun skip(manga: Manga, trackers: Set<Long>) {
        finder.leaveOut(manga, trackers)
        store.keptOff(manga.id, trackers, finder.leftOutAs(manga))
    }

    /** Keeps [manga] off the trackers of its links that [are] undone, and those [pending]. Returns these links. */
    private suspend fun leaveOutThose(manga: Manga, pending: List<Long>, are: (Track) -> Boolean): List<Track> {
        val (gone, left) = finder.links(manga).partition(are)
        if (left.isEmpty()) {
            leaveOutEverywhere(manga)
        } else {
            finder.leaveOut(manga, (gone.map { it.trackerId } + pending).toSet())
        }
        return gone
    }

    /**
     * Takes [manga] off all trackers, with [isOffLists] also off the user's lists there, for good. Returns the trackers
     * whose lists it is still on, by their ids: no answer, or they can't do that.
     */
    suspend fun stop(manga: Manga, isOffLists: Boolean): List<Long> = withoutLinking(manga.id) {
        leaveOutEverywhere(manga)
        unlink(manga, finder.links(manga)) { !isOffLists || delete(it) }
    }

    /** Unlinks [manga] from the trackers with [ids] and leaves the user's lists as they are. */
    internal suspend fun unlink(manga: Manga, ids: Set<Long>) = linking.withLock {
        val _ = unlink(manga, finder.links(manga).filter { it.trackerId in ids }) { true }
    }

    /** Runs [block] with nothing of the series [mangaId] on its way to a tracker. */
    private suspend fun <T> withoutLinking(mangaId: Long, block: suspend () -> T): T {
        change(mangaId) { emptyList() }
        leaveLine(mangaId)
        save()
        fills.update { it - mangaId }
        return linking.withLock { withContext(NonCancellable) { block() } }
    }

    /** Returns the trackers where what is [settled] on the user's list wasn't. */
    private suspend fun unlink(manga: Manga, links: List<Track>, settled: suspend (Track) -> Boolean): List<Long> {
        if (links.isEmpty()) return emptyList()
        val left = links.filter { link ->
            finder.unlink(manga, link.trackerId)
            !settled(link)
        }
        val trackers = links.mapTo(HashSet()) { it.trackerId }
        matched.remove(manga, trackers)
        store.forget(manga.id, trackers)
        return left.map { it.trackerId }
    }

    private suspend fun delete(link: Track): Boolean = onList(link) {
        (it as DeletableTracker).delete(link)
        true
    }

    /** What [change] says with the tracker of [link], false without an answer. */
    private suspend fun onList(link: Track, change: suspend (Tracker) -> Boolean): Boolean = try {
        finder.loggedIn(link.trackerId)?.let { change(it) } == true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        logcat(LogPriority.WARN, e) { "${finder.nameOf(link.trackerId)}: the list stays as it is" }
        false
    }

    /**
     * The entry with [id] on a tracker, which is put on the user's list [isPrivate] when it is new there. [isChange]: the
     * series is on others. [isMatched]: MangaBaka gave the id. [isInLibrary]: it was picked for one in the library, and
     * is dropped if that leaves it. [isKept]: a scan left it to him, whatever became of that one since. One that
     * [hasFailed] may have been refused: [said] is what the tracker said to it, and [needsLogin] that it wants the user to
     * log in. It is for the [account] he had there, if that is known. [isThoughHidden]: he picked it while the series was
     * locked or in incognito.
     */
    @Serializable
    data class Pick(
        val trackerId: Long,
        val id: String,
        val hasFailed: Boolean = false,
        val isPrivate: Boolean = false,
        val isChange: Boolean = false,
        val isMatched: Boolean = false,
        val isInLibrary: Boolean = false,
        val said: String? = null,
        val needsLogin: Boolean = false,
        val isKept: Boolean = false,
        val account: Int? = null,
        val isThoughHidden: Boolean = false,
    ) {
        internal fun anew() = copy(hasFailed = false, said = null, needsLogin = false)

        internal fun refusedFor(why: Refusal) =
            copy(hasFailed = true, said = (why as? Refusal.No)?.words, needsLogin = why == Refusal.LoggedOut)
    }

    /**
     * A series in line: [expected] are the trackers its source names an entry on, by their ids, [isByHand] that the
     * user had it tracked, [isInLibrary] that it is dropped if it leaves the library, [isPrivate] that its new entries are
     * private. [on] are the trackers it is put on because the library is, by their ids, and [only] those he had it tracked
     * on, null for all. [isRead]: he read of it. What he had tracked goes only to the [accounts] he had then, by the
     * trackers' ids, and [isThoughHidden] if the series was locked or in incognito already.
     */
    @Serializable
    private data class InLine(
        val expected: List<Long>,
        val isByHand: Boolean = false,
        val isInLibrary: Boolean = false,
        val isPrivate: Boolean = false,
        val on: List<Long> = emptyList(),
        val only: Set<Long>? = null,
        val isRead: Boolean = false,
        val isThoughHidden: Boolean = false,
        val accounts: Map<Long, Int> = emptyMap(),
    ) {
        fun with(old: InLine?) = copy(
            isByHand = isByHand || old?.isByHand == true,
            isPrivate = isPrivate || old?.isPrivate == true,
            on = on.ifEmpty { old?.on.orEmpty() },
            only = when {
                old?.isByHand != true -> only
                !isByHand -> old.only
                else -> old.only?.let { only?.plus(it) }
            },
            isRead = isRead || old?.isRead == true,
            isThoughHidden = isThoughHidden || old?.isThoughHidden == true,
            accounts = old?.accounts.orEmpty() + accounts,
        )
    }

    /**
     * The catalog is asked for the entries of a series on other trackers; it had those on [added] once it no longer
     * [isAsking].
     */
    data class Fill(val isAsking: Boolean, val added: List<Long> = emptyList())

    /** What was linked while a series has so many [pages] open, null when it can't be undone any more. */
    private data class Visit(val pages: Int = 1, val made: List<ScanStore.Made>? = emptyList())

    companion object {
        private const val NOT_FOUND = 404

        /** The user name of all who log in without one. */
        private const val NO_NAME = "user"
        private const val TOO_MANY_REQUESTS = 429
        private const val TRIES = 5

        /** More covers than fit beside each other. */
        private const val SHOWN = 12

        /** Android stops work after ten minutes. */
        private val LONGEST = 8.minutes
        private val TOGETHER = 10.seconds
        private val SAVED_EVERY = 10.seconds

        /** Reads what earlier versions kept too, which had more in it. */
        private val older = Json { ignoreUnknownKeys = true }

        val instance: AutoTracking by lazy { Injekt.get<Application>().metroGraph<AutoTrackingGraph>().autoTracking }
    }
}

@ContributesTo(AppScope::class)
interface AutoTrackingGraph {
    val autoTracking: AutoTracking
    val libraryScan: LibraryScan
    val untracked: Untracked
    val trackingAnswers: TrackingAnswers
    val matchedLinks: MatchedLinks
    val seriesTrackings: SeriesTrackings
    val listChanges: ListChanges
}
