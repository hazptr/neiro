package neiro.track

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import neiro.data.db.NeiroDb
import neiro.trackers.Tracker
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import java.util.concurrent.ConcurrentHashMap

/**
 * Who the user is logged in as on his [trackers], which are in their order in the settings, and which login is
 * [lost]: one its site turned down, or one that didn't come along with a restore.
 */
class Logins internal constructor(
    private val trackers: List<Tracker>,
    db: NeiroDb,
    preferences: PreferenceStore,
    scope: CoroutineScope,
) {
    /** The trackers that wait for a login, by their ids, and what the one was that is lost: with another they go on. */
    private val waiting = Held(
        preferences.getObjectFromString(
            key = Preference.appStateKey("neiro_tracking_logins_lost"),
            defaultValue = emptyMap(),
            serializer = { Json.encodeToString(it) },
            deserializer = { Json.decodeFromString<Map<Long, Int>>(it) },
        ),
    )

    /** The trackers he logged out of himself, by their ids, until he logs in again. */
    private val left = preferences.getStringSet(Preference.appStateKey("neiro_logins_left"), emptySet())

    /** Those of [lost] he was told of and wants to leave for now, as long. */
    private val put = preferences.getStringSet(Preference.appStateKey("neiro_logins_put_off"), emptySet())

    /** The logins that were turned down since [triesAgain], by tracker. */
    private val turnedDown = ConcurrentHashMap<Long, Int>()

    /** The trackers he is logged in to, also those that link by themselves. */
    fun all(): List<Tracker> = trackers.filter { it.isLoggedIn }

    /** Those of [all] that series are put on by their ids. */
    fun own(): List<Tracker> = all().filter { it.site != null }

    fun isIn(trackerId: Long): Boolean = trackers.any { it.id == trackerId && it.isLoggedIn }

    /** [all], at once and each time they are others. */
    val changes: Flow<List<Tracker>> = combine(trackers.map { it.logins }) { all() }.distinctUntilChanged()

    /** Tells his account on a tracker from another, also once he logged in to it anew; null when it isn't known. */
    fun accountOf(trackerId: Long): Int? = trackers.find { it.id == trackerId }?.account?.ifEmpty { null }?.hashCode()

    /** Tells the login on a tracker from another, 0 without one. */
    fun loginOf(trackerId: Long): Int = trackers.find { it.id == trackerId }?.login ?: 0

    // Lost

    /** A tracker he has to log in to again. [isPutOff]: he knows, and is only told where he looks for it. */
    data class Lost(val id: Long, val name: String, val isPutOff: Boolean)

    private val linked: Flow<Set<Long>> = db.followed("manga_track").map {
        db.query(
            """
            SELECT DISTINCT t.tracker_id FROM manga_track t JOIN manga m ON m.id = t.manga_id
            WHERE m.user_favorite_at IS NOT NULL
            """,
        ) { getLong(0)!! }.toSet()
    }

    /** Those the library waits for or has links to, but for the ones he left himself. */
    val lost: Flow<List<Lost>> =
        combine(linked, changes, waiting.changes(), left.changes(), put.changes()) { linked, all, waiting, left, put ->
            val missed = waiting.keys + (linked - all.mapTo(HashSet()) { it.id })
            trackers.filter { it.site != null && it.id in missed && "${it.id}" !in left }
                .map { Lost(it.id, it.name, isPutOff = "${it.id}" in put) }
        }.distinctUntilChanged()

    /** He doesn't want to hear of those that are [lost] now. */
    fun putOff(trackerIds: Collection<Long>) = put.add(trackerIds)

    /** The user logs out of a tracker, which is no loss. */
    fun logOut(trackerId: Long) {
        left.add(listOf(trackerId))
        trackers.find { it.id == trackerId }?.logOut()
    }

    init {
        scope.launch {
            combine(changes, waiting.changes()) { all, waiting -> all.map { it.id } - waiting.keys }.collect { back ->
                left.remove(back)
                put.remove(back)
            }
        }
    }

    // Turned down

    /** The site of a tracker didn't take its [login]. */
    fun turnedDown(trackerId: Long, login: Int) {
        turnedDown[trackerId] = login
    }

    /** Whether a tracker can be asked for something: he is logged in, and that wasn't turned down. */
    fun isGood(trackerId: Long): Boolean = !turnedDown.containsKey(trackerId) && isIn(trackerId)

    fun isTurnedDown(trackerId: Long): Boolean = turnedDown.containsKey(trackerId)

    /** Each login may be good again. */
    fun triesAgain() = turnedDown.clear()

    /** The library goes on on [trackerIds] once they have another login than now. */
    fun waitFor(trackerIds: Collection<Long>) {
        if (trackerIds.isNotEmpty()) change { trackerIds.associateWith { id -> turnedDown[id] ?: 0 } + it }
    }

    /** The library doesn't wait for a login on [trackerIds]. */
    fun waitsNoMore(trackerIds: Set<Long>) = change { it - trackerIds }

    /** The trackers the library waits for a login on, by their ids. */
    val awaited: Flow<Set<Long>> = waiting.changes().map { it.keys }

    /** Those of [awaited] he logged in to again, each time. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val renewed: Flow<Set<Long>> = waiting.changes().flatMapLatest { lost ->
        val those = trackers.filter { it.id in lost }
        combine(those.map { it.logins }) {
            those.filter { it.isLoggedIn && it.login != lost[it.id] }.mapTo(HashSet()) { it.id }
        }
    }.filter { it.isNotEmpty() }

    private fun change(to: (Map<Long, Int>) -> Map<Long, Int>) = synchronized(waiting) {
        waiting.set(to(waiting.get()))
    }

    private fun Preference<Set<String>>.add(ids: Collection<Long>) = synchronized(this) {
        set(get() + ids.map(Long::toString))
    }

    private fun Preference<Set<String>>.remove(ids: Collection<Long>) = synchronized(this) {
        val now = get()
        val kept = now - ids.mapTo(HashSet()) { "$it" }
        if (kept.size < now.size) set(kept)
    }
}
