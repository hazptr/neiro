package neiro.track

import android.app.Application
import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.track.model.AutoTrackState
import eu.kanade.domain.track.service.TrackPreferences
import eu.kanade.tachiyomi.data.track.DeletableTracker
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.data.track.model.TrackSearch
import eu.kanade.tachiyomi.network.HttpException
import eu.kanade.tachiyomi.util.system.isOnline
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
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
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Links series to their entries on trackers without anyone waiting for it: what the user picked ([track]), series he
 * had tracked by the ids their source names ([trackByIds]), and, on the trackers he has the library tracked on
 * ([TrackingAnswers]), the started series of the library whose source names an id: all of them after his yes
 * ([LibraryRun]), later ones once read or once their source names another id. An entry already on the user's list
 * stays as it is ([ListEntry]). What he took off isn't put back.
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
    preferenceStore: PreferenceStore,
) {
    /** The series still to be put on trackers by their ids. */
    private val waiting = Held(
        preferenceStore.getObjectFromString(
            key = Preference.appStateKey("neiro_tracking_waiting"),
            defaultValue = emptyMap(),
            serializer = { Json.encodeToString(it) },
            deserializer = { Json.decodeFromString<Map<Long, InLine>>(it) },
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

    private val library = Held(
        preferenceStore.getObjectFromString(
            key = Preference.appStateKey("neiro_tracking_library"),
            defaultValue = LibraryRun(),
            serializer = { Json.encodeToString(it) },
            deserializer = { Json.decodeFromString<LibraryRun>(it) },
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

    /** The trackers that turned out to be logged out in this [run], and the logins they didn't take. */
    private val loggedOut = HashMap<Long, Int>()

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

    init {
        appScope.launch { goOnAfterLogin() }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun goOnAfterLogin() = loginsLost.changes().flatMapLatest { lost ->
        val logins = lost.keys.mapNotNull(finder::tracker).flatMap {
            listOf(trackPreferences.trackPassword(it).changes(), trackPreferences.trackToken(it).changes())
        }
        combine(logins) { lost.filter { (id, login) -> finder.loggedIn(id) != null && loginOf(id) != login }.keys }
    }.collect { renewed ->
        if (renewed.isEmpty()) return@collect
        changeLost { it - renewed }
        lineUpLibrary()
    }

    /** Tells the login of the tracker with [id] from another, 0 without one. */
    private fun loginOf(id: Long): Int {
        val tracker = finder.loggedIn(id) ?: return 0
        return (trackPreferences.trackPassword(tracker).get() to trackPreferences.trackToken(tracker).get()).hashCode()
    }

    private fun changeLost(to: (Map<Long, Int>) -> Map<Long, Int>) =
        synchronized(loginsLost) { loginsLost.set(to(loginsLost.get())) }

    /** The trackers the library waits for a login on, by their ids. */
    val awaitsLogin: Flow<Set<Long>> get() = loginsLost.changes().map { it.keys }

    // The library

    /** [count] series of the library, and the [first] of them, those read last. */
    data class Found(val count: Int, val first: List<Manga>)

    /** The started series of the library that would go on [trackers], or more of them, with the other answer as it is. */
    suspend fun countLibrary(trackers: Collection<Long>): Found {
        val found = finder.library(trackers.toSet())
        return Found(found.size, found.sortedByDescending { it.lastRead }.take(SHOWN).map { it.manga })
    }

    /** Whether more series of the library follow as they are read. */
    val followsReading: Boolean get() = trackPreferences.autoUpdateTrack.get()

    /** The answer to whether the library is tracked on [trackers]. With yes the series in it follow. */
    fun trackLibrary(trackers: Collection<Long>, isTracked: Boolean) {
        said.setLibrary(trackers, isTracked)
        changeLost { it - trackers.toSet() }
        if (isTracked) appScope.launch { lineUpLibrary() }
    }

    /** The answer to whether MangaBaka may be asked. With yes the series follow that wait for nothing else. */
    fun matchWithMangaBaka(isUsed: Boolean) {
        said.setMangaBaka(isUsed)
        if (isUsed) appScope.launch { lineUpLibrary() }
    }

    /** Puts the library in line, or [only] those series of it. */
    internal suspend fun lineUpLibrary(only: Set<Long>? = null) {
        val on = said.trackedOn()
        val series = finder.library(on).filter { only == null || it.manga.id in only }
        val ids = loggedInOf(on)
        synchronized(waiting) {
            val now = waiting.get()
            val new = series.filter { now[it.manga.id]?.let { line -> line.isCounted && line.on == ids } != true }
            if (new.isEmpty()) return
            waiting.set(
                now + new.associate {
                    val line = InLine(expected = it.named, isCounted = it.isAsked, isInLibrary = true, on = ids)
                    it.manga.id to line.with(now[it.manga.id])
                },
            )
            val asked = new.count { it.isAsked && now[it.manga.id]?.isCounted != true }
            val run = library.get().takeUnless { it.isOver } ?: LibraryRun()
            if (asked > 0) library.set(run.copy(total = run.total + asked))
        }
        AutoTrackingWorker.start(context)
    }

    /**
     * How far MangaBaka is with the library, null when there is nothing to say: no run that needs it, or one that waits
     * for a connection. Once over it stays until [forgetLibraryRun].
     */
    val libraryRun: Flow<LibraryRun?> by lazy {
        combine(library.changes(), AutoTrackingWorker.isRunning(context).withoutGaps()) { run, isRunning ->
            run.takeIf { it.total > 0 && (it.isOver || isRunning) }
        }.distinctUntilChanged().flowOn(Dispatchers.Default)
    }

    /** The end of the run was seen. */
    fun forgetLibraryRun() = synchronized(waiting) { if (library.get().isOver) library.set(LibraryRun()) }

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
        val new = newIds.getAndUpdate { emptySet() }
        if (new.isNotEmpty()) lineUpLibrary(only = new)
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

    /** The user unlinked the series [mangaId] from a tracker. Off the last one, it isn't tracked by itself any more. */
    fun onUnlinked(mangaId: Long, trackerId: Long) {
        // One that links by itself says nothing of the others
        if (TrackFinder.trackerOf(trackerId) == null) return
        appScope.launch {
            val manga = getManga.await(mangaId) ?: return@launch
            matched.remove(manga, setOf(trackerId))
            if (finder.links(manga).any { it.trackerId != trackerId }) {
                finder.leaveOut(manga, setOf(trackerId))
            } else {
                finder.leaveOutEverywhere(manga)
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
            lineUp(target.id, line.copy(expected = expected, isCounted = false))
        } else if (picks.isNotEmpty()) {
            AutoTrackingWorker.start(context)
        }
    }

    /** What was picked for the series [mangaId], until it is linked. */
    fun picks(mangaId: Long): Flow<List<Pick>> = picked.changes().map { it[mangaId].orEmpty() }.distinctUntilChanged()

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

    private fun inLine(mangaId: Long): Flow<InLine?> = waiting.changes().map { it[mangaId] }.distinctUntilChanged()

    /** What the catalog is asked for the series [mangaId], or was last while its page is open. */
    fun fill(mangaId: Long): Flow<Fill?> = fills.map { it[mangaId] }.distinctUntilChanged()

    /** Links the series [mangaId] to [picks], as soon as there is a connection. */
    fun track(mangaId: Long, picks: List<Pick>) {
        if (picks.any { it.isChange }) onVisit(mangaId) { it.copy(made = null) }
        change(mangaId) { it.replacedBy(picks) }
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
     * also where he took it off before. [isPrivate]: only where entries can be private, and as such.
     */
    suspend fun trackByIds(manga: Manga, isEverywhere: Boolean = true, isPrivate: Boolean = false) {
        if (isEverywhere) finder.letIn(manga)
        if (isPrivate) finder.keepPrivate(manga)
        val expected = namedOf(manga, finder.missing(manga, isByHand = true))
        val line = InLine(expected, isByHand = true, isInLibrary = manga.favorite, isPrivate = isPrivate)
        lineUp(manga.id, line)
    }

    /** The user was told what of the series [mangaId] didn't get linked. */
    fun forgetFailed(mangaId: Long) = change(mangaId) { all -> all.filterNot { it.hasFailed } }

    private fun change(mangaId: Long, to: (List<Pick>) -> List<Pick>) = synchronized(picked) {
        val all = picked.get()
        val now = to(all[mangaId].orEmpty())
        picked.set(if (now.isEmpty()) all - mangaId else all + (mangaId to now))
    }

    /** Puts the series [mangaId] in line if there is a tracker it is to be on and isn't yet. */
    internal suspend fun consider(mangaId: Long) {
        val manga = getManga.await(mangaId) ?: return
        val missing = missing(manga)
        if (missing.isEmpty()) return
        lineUp(mangaId, InLine(namedOf(manga, missing), isInLibrary = true, on = loggedInOf(said.trackedOn())))
    }

    private fun lineUp(mangaId: Long, line: InLine) {
        synchronized(waiting) {
            val all = waiting.get()
            waiting.set(all + (mangaId to line.with(all[mangaId])))
        }
        AutoTrackingWorker.start(context)
    }

    private fun loggedInOf(trackers: Set<Long>): List<Long> = trackers.filter { finder.loggedIn(it) != null }

    /** Those of [trackers] that the source of [manga] names an entry on. */
    private suspend fun namedOf(manga: Manga, trackers: Map<MangaTracker, Tracker>): List<Long> {
        val named = finder.sourceIds(manga).keys
        return trackers.filterKeys { it in named }.map { it.value.id }
    }

    /** The trackers [manga] is to be put on by itself. */
    private suspend fun missing(manga: Manga, isByHand: Boolean = false): Map<MangaTracker, Tracker> {
        if (isByHand) return finder.missing(manga, isByHand = true)
        if (said.trackedOn().isEmpty() || getChapters.await(manga.id).none { it.read }) return emptyMap()
        return finder.missing(manga)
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

    /** Goes through what was picked and the series in line: first what the user is waiting for, the library last. */
    suspend fun run(longest: Duration = LONGEST): Outcome = running.withLock {
        val began = TimeSource.Monotonic.markNow()
        var saved = began
        val tried = HashSet<Any>()
        loggedOut.clear()
        var hasLinked = false
        var isLong = false
        var isRefused = false
        try {
            while (true) {
                for ((id, picks) in picked.get()) {
                    for (pick in picks) {
                        if (pick.hasFailed || !tried.add(id to pick)) continue
                        if (link(id, pick)) hasLinked = true
                    }
                }
                val open = picked.get().filterValues { picks -> picks.any { !it.hasFailed } }.keys
                val (id, line) = waiting.get().entries.filter { it.key !in tried && it.key !in open }
                    .minByOrNull { (_, line) -> line.turn } ?: break
                if (tried.isNotEmpty() && began.elapsedNow() > longest) {
                    isLong = true
                    break
                }
                tried += id
                if (goOn(id, line)) hasLinked = true
                if (saved.elapsedNow() > SAVED_EVERY) {
                    save()
                    saved = TimeSource.Monotonic.markNow()
                }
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

    /** Stores what [run] came to: until then it is only in memory, and would be gone through again. */
    private fun save() = synchronized(waiting) {
        waiting.save()
        library.save()
        failed.save()
        finder.saveAnswers()
    }

    /** What still isn't linked waits for the next chapter read; what was picked won't be tried again. */
    private fun giveUp() {
        vain.set(0)
        picked.get().keys.forEach { id -> change(id) { all -> all.map { it.copy(hasFailed = true) } } }
        synchronized(waiting) {
            val left = waiting.get()
            failed.set(failed.get() + left.keys.map { "$it" })
            count(left.values.count { it.isCounted })
            waiting.set(left.mapValues { it.value.copy(isCounted = false) })
            save()
        }
    }

    /** [of] so many series MangaBaka is through, and it matched so many of them. */
    private fun count(of: Int, matched: Int = 0) {
        val run = library.get()
        if (of > 0 && run.total > 0) library.hold(run.copy(done = run.done + of, matched = run.matched + matched))
    }

    /** Returns whether the series [mangaId] is done with. */
    private suspend fun goOn(mangaId: Long, line: InLine): Boolean {
        val manga = getManga.await(mangaId)?.takeIf { it.favorite || !line.isInLibrary }
        try {
            if (manga != null && !track(manga, line)) return false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is HttpException && e.code == TOO_MANY_REQUESTS) throw e
            logcat(LogPriority.WARN, e) { "Tracking a series put off" }
            return false
        }
        val links = manga?.let { finder.links(it) }.orEmpty()
        val isMatched = manga != null && matched.among(manga, links).isNotEmpty()
        // One that isn't to be tracked any more, as in incognito, hasn't failed
        val hasFailed = manga != null && !finder.isTracked(manga) && missing(manga, line.isByHand).isNotEmpty()
        failed.hold(if (hasFailed) failed.get() + "$mangaId" else failed.get() - "$mangaId")
        if (manga != null) finder.forgetAnswer(manga)
        val lost = line.on.filter { it in loggedOut || finder.loggedIn(it) == null }
        if (lost.isNotEmpty()) changeLost { now -> lost.associateWith { loggedOut[it] ?: 0 } + now }
        leaveLine(mangaId, isMatched)
        return true
    }

    private fun leaveLine(mangaId: Long, isMatched: Boolean = false) = synchronized(waiting) {
        val all = waiting.get()
        val line = all[mangaId] ?: return@synchronized
        waiting.hold(all - mangaId)
        if (line.isCounted) count(of = 1, matched = if (isMatched) 1 else 0)
    }

    /**
     * Returns false when something has to be tried again. An entry that is on one of his lists is linked as it is. Whether
     * the new ones are private is decided once for all, when each list that may have a private one was read. Nothing waits
     * for a tracker that he is logged out of.
     */
    private suspend fun track(manga: Manga, line: InLine): Boolean {
        val missing = missing(manga, line.isByHand)
        val named = finder.sourceIds(manga)
        val isWanted = { manga.id in waiting.get() }
        var isDone = true
        val unread = missing.filterValues { it.supportsPrivateTracking }.keys.toMutableSet()
        val new = ArrayList<New>()

        suspend fun ask(tracker: Tracker, pick: Pick, block: suspend () -> Link): Link {
            val link = answerOf(tracker, block)
            if (link == Link.Later) isDone = false
            if (link is Link.Refused) tell(manga.id, pick, link.why, line.isByHand)
            return link
        }

        suspend fun read(site: MangaTracker, tracker: Tracker, id: String, isMatched: Boolean) {
            // Each of the library's would only be told the same
            if (!line.isByHand && tracker.id in loggedOut) {
                unread -= site
                return
            }
            val pick = Pick(tracker.id, id, isPrivate = line.isPrivate, isMatched = isMatched)
            val link = ask(tracker, pick) {
                val entry = finder.entry(tracker, id) ?: return@ask Link.None
                if (ListEntry.readList(tracker, entry)) {
                    return@ask link(tracker, pick, entry, manga.id, isWanted, isListed = true)
                }
                new += New(tracker, pick, entry)
                Link.None
            }
            // The next login may be long in coming, or never
            if (link == Link.Made || link == Link.None || link == Link.Refused(Refusal.LoggedOut)) unread -= site
        }

        suspend fun add() {
            val isPrivate = line.isPrivate || finder.isPrivate(manga)
            for (it in new.toList()) {
                // Where he said so himself it goes in any case
                val isPicked = line.isByHand && !line.isPrivate && !it.pick.isMatched
                if (!isPicked && !isPrivate && unread.isNotEmpty()) continue
                new -= it
                if (!isPicked && isPrivate && !it.tracker.supportsPrivateTracking) continue
                val pick = it.pick.copy(isPrivate = isPrivate && it.tracker.supportsPrivateTracking)
                val _ = ask(it.tracker, pick) {
                    link(it.tracker, pick, it.entry, manga.id, isWanted, isListed = false)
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
        if (unnamed.isEmpty()) return isDone
        fills.update { it + (manga.id to Fill(isAsking = true)) }
        var end: Fill? = null
        try {
            val ids = finder.ids(manga, unnamed, byLinked = line.isByHand)
            unread.retainAll(ids.keys)
            for ((site, tracker) in others) {
                ids[site]?.let { read(site, tracker, it, isMatched = true) }
            }
            add()
            val linked = finder.links(manga).map { it.trackerId }
            if (isDone) end = Fill(isAsking = false, others.values.map { it.id }.filter { it in linked })
        } finally {
            // What came of it matters only to an open page
            val said = end?.takeIf { isWanted() && manga.id in visits.value }
            fills.update { if (said != null) it + (manga.id to said) else it - manga.id }
        }
        return isDone
    }

    /** An [entry] a tracker has for [pick] and that isn't on the user's list there. */
    private class New(val tracker: Tracker, val pick: Pick, val entry: TrackSearch)

    private suspend fun link(mangaId: Long, pick: Pick): Boolean {
        val tracker = finder.loggedIn(pick.trackerId)
        val manga = getManga.await(mangaId)?.takeIf { it.favorite || !pick.isInLibrary }
        val link = when {
            // Nothing to link any more
            manga == null -> Link.Made

            tracker == null -> Link.Refused(Refusal.LoggedOut)

            else -> answerOf(tracker) {
                val entry = finder.entry(tracker, pick.id) ?: return@answerOf Link.None
                link(tracker, pick, entry, mangaId, { pick in picked.get()[mangaId].orEmpty() })
            }
        }
        val failed = when (link) {
            Link.Later -> return false
            Link.Made -> null
            Link.None -> pick.copy(hasFailed = true)
            is Link.Refused -> pick.refusedFor(link.why)
        }
        change(mangaId) { all -> all.mapNotNull { if (it == pick) failed else it } }
        return true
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

        /** There is none, on his list yet or at all, or it isn't wanted any more. */
        data object None : Link

        /** It has to be tried again. */
        data object Later : Link
        data class Refused(val why: Refusal) : Link
    }

    /** Links [entry], what [tracker] has for [pick], if it still [isWanted]. [isListed] as in [ListEntry.link]. */
    private suspend fun link(
        tracker: Tracker,
        pick: Pick,
        entry: TrackSearch,
        mangaId: Long,
        isWanted: () -> Boolean,
        isListed: Boolean? = null,
    ): Link = linking.withLock {
        if (!isWanted()) return@withLock Link.None
        withContext(NonCancellable) {
            // One on the list stays as it is there
            if (isListed != true) entry.private = pick.isPrivate
            val isNew = listEntry.link(tracker, entry, mangaId, pick.isChange, isListed) ?: return@withContext
            if (pick.isMatched) getManga.await(mangaId)?.let { matched.add(it, tracker.id, entry.remote_id) }
            onVisit(mangaId) { it.copy(made = it.made?.plus(Made(tracker.id, entry.remote_id, isNew))) }
        }
        Link.Made
    }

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
     * Takes back what was linked for [manga] since its page is open, and what is about to be: entries that are new on
     * the user's lists go from there too. It isn't tracked there by itself again.
     */
    suspend fun undo(manga: Manga) {
        // Those MangaBaka is still asked for have no pick
        val asked = waiting.get()[manga.id]?.let { missing(manga, it.isByHand) }.orEmpty().values.map { it.id }
        val pending = pendingNow(manga.id).map { it.trackerId } + asked
        withoutLinking(manga.id) {
            val undone = visits.value[manga.id]?.made.orEmpty()
            // Not one that was put there since
            val (gone, left) = finder.links(manga).partition { link -> undone.any { it.isOf(link) } }
            if (left.isEmpty()) {
                finder.leaveOutEverywhere(manga)
            } else {
                finder.leaveOut(manga, (gone.map { it.trackerId } + pending).toSet())
            }
            val _ = unlink(manga, gone) { link -> undone.any { it.isNew && it.isOf(link) } }
            onVisit(manga.id) { it.copy(made = it.made?.let { emptyList() }) }
        }
    }

    /**
     * Takes [manga] off all trackers, with [isOffLists] also off the user's lists there, for good. Returns the trackers
     * whose lists it is still on, by their ids: no answer, or they can't do that.
     */
    suspend fun stop(manga: Manga, isOffLists: Boolean): List<Long> = withoutLinking(manga.id) {
        finder.leaveOutEverywhere(manga)
        unlink(manga, finder.links(manga)) { isOffLists }
    }

    /** Unlinks [manga] from the trackers with [ids] and leaves the user's lists as they are. */
    internal suspend fun unlink(manga: Manga, ids: Set<Long>) = linking.withLock {
        val _ = unlink(manga, finder.links(manga).filter { it.trackerId in ids }) { false }
    }

    /** Runs [block] with nothing of the series [mangaId] on its way to a tracker. */
    private suspend fun <T> withoutLinking(mangaId: Long, block: suspend () -> T): T {
        change(mangaId) { emptyList() }
        leaveLine(mangaId)
        save()
        fills.update { it - mangaId }
        return linking.withLock { withContext(NonCancellable) { block() } }
    }

    private suspend fun unlink(manga: Manga, links: List<Track>, isDeleted: (Track) -> Boolean): List<Long> {
        val left = links.filter { link ->
            finder.unlink(manga, link.trackerId)
            isDeleted(link) && !delete(link)
        }
        matched.remove(manga, links.mapTo(HashSet()) { it.trackerId })
        return left.map { it.trackerId }
    }

    private suspend fun delete(link: Track): Boolean = try {
        val tracker = finder.loggedIn(link.trackerId) as? DeletableTracker
        tracker?.delete(link)
        tracker != null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        logcat(LogPriority.WARN, e) { "${finder.nameOf(link.trackerId)}: not taken off the list" }
        false
    }

    /**
     * The entry with [id] on a tracker, which is put on the user's list [isPrivate] when it is new there. [isChange]: the
     * series is on others. [isMatched]: MangaBaka gave the id. [isInLibrary]: it was picked for one in the library, and
     * is dropped if that leaves it. One that [hasFailed] may have been refused: [said] is what the tracker said to it, and
     * [needsLogin] that it wants the user to log in.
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
    ) {
        internal fun refusedFor(why: Refusal) =
            copy(hasFailed = true, said = (why as? Refusal.No)?.words, needsLogin = why == Refusal.LoggedOut)
    }

    /**
     * A series in line: [expected] are the trackers its source names an entry on, by their ids, [isByHand] that the
     * user had it tracked, [isCounted] that it is one of a [LibraryRun], [isInLibrary] that it is dropped if it leaves
     * the library, [isPrivate] that its new entries are private. [on] are the trackers it is put on because the library is,
     * by their ids.
     */
    @Serializable
    private data class InLine(
        val expected: List<Long>,
        val isByHand: Boolean = false,
        val isCounted: Boolean = false,
        val isInLibrary: Boolean = false,
        val isPrivate: Boolean = false,
        val on: List<Long> = emptyList(),
    ) {
        val turn: Int
            get() = when {
                isByHand -> 0
                isCounted -> 2
                else -> 1
            }

        fun with(old: InLine?) = copy(
            isByHand = isByHand || old?.isByHand == true,
            isCounted = isCounted || old?.isCounted == true,
            isPrivate = isPrivate || old?.isPrivate == true,
            on = on.ifEmpty { old?.on.orEmpty() },
        )
    }

    /**
     * The catalog is asked for the entries of a series on other trackers; it had those on [added] once it no longer
     * [isAsking].
     */
    data class Fill(val isAsking: Boolean, val added: List<Long> = emptyList())

    /** A link, and whether its entry [isNew] on the user's list. */
    private class Made(val trackerId: Long, val remoteId: Long, val isNew: Boolean) {
        fun isOf(link: Track) = link.trackerId == trackerId && link.remoteId == remoteId
    }

    /** What was linked while a series has so many [pages] open, null when it can't be undone any more. */
    private data class Visit(val pages: Int = 1, val made: List<Made>? = emptyList())

    companion object {
        private const val NOT_FOUND = 404
        private const val TOO_MANY_REQUESTS = 429
        private const val TRIES = 5

        /** More covers than fit beside each other. */
        private const val SHOWN = 12

        /** Android stops work after ten minutes. */
        private val LONGEST = 8.minutes
        private val TOGETHER = 10.seconds
        private val SAVED_EVERY = 10.seconds

        /** Reads picks of before 0.21.3.48 too, which had more in them. */
        private val older = Json { ignoreUnknownKeys = true }

        val instance: AutoTracking by lazy { Injekt.get<Application>().metroGraph<AutoTrackingGraph>().autoTracking }
    }
}

/** How far MangaBaka is with the series of the library it is asked about: [done] of [total], and [matched] so many. */
@Serializable
data class LibraryRun(val total: Int = 0, val done: Int = 0, val matched: Int = 0) {
    val isOver: Boolean get() = done >= total
}

@ContributesTo(AppScope::class)
interface AutoTrackingGraph {
    val autoTracking: AutoTracking
    val metadataRefresh: MetadataRefresh
    val trackingAnswers: TrackingAnswers
    val matchedLinks: MatchedLinks
    val seriesTrackings: SeriesTrackings
    val listChanges: ListChanges
}
