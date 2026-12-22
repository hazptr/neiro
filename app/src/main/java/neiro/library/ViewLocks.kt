package neiro.library

import android.app.Application
import android.content.Context
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.backup.models.BackupCategory
import eu.kanade.tachiyomi.util.system.AuthenticatorUtil
import eu.kanade.tachiyomi.util.system.AuthenticatorUtil.isAuthenticationSupported
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import logcat.LogPriority
import mihon.core.metro.metroGraph
import neiro.category.CategoryParents
import neiro.data.db.NeiroDb
import neiro.data.db.NeiroTables
import tachiyomi.core.common.preference.CheckboxState
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.category.model.Category
import tachiyomi.i18n.MR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.time.Duration.Companion.seconds

/** A library view's lock: [Locked] shows its tile with a padlock, [Hidden] shows no tile until revealed. */
enum class ViewLock { Locked, Hidden }

/**
 * Which views are closed right now, from each category's own lock ([locks]), the nesting ([parents]: parent id by
 * child id) and the views unlocked this session ([unlocked]). A category is closed while its own lock or its parent's
 * is closed; a lock is closed until its view is unlocked. Unlocking a parent opens the parent's lock only: a subview
 * with a lock of its own stays closed until it is unlocked too.
 */
data class LockState(
    val locks: Map<Long, ViewLock> = emptyMap(),
    val parents: Map<Long, Long> = emptyMap(),
    val unlocked: Set<Long> = emptySet(),
) {
    /** The closed locks over [categoryId]: its own and its parent's, while not unlocked. */
    private fun closedLocks(categoryId: Long): List<ViewLock> = listOfNotNull(
        locks[categoryId]?.takeIf { categoryId !in unlocked },
        parents[categoryId]?.let { parent -> locks[parent]?.takeIf { parent !in unlocked } },
    )

    /** Whether [categoryId]'s series are out of sight: its lock or its parent's is closed. */
    fun isClosed(categoryId: Long): Boolean = closedLocks(categoryId).isNotEmpty()

    /** Whether [categoryId] has no tile or pill: a closed lock over it hides it. */
    fun isHidden(categoryId: Long): Boolean = ViewLock.Hidden in closedLocks(categoryId)

    /** The strongest lock over [categoryId] (its own or its parent's), open or not. */
    fun openedLock(categoryId: Long): ViewLock? =
        listOfNotNull(locks[categoryId], parents[categoryId]?.let(locks::get)).maxOrNull()

    /** Whether [categoryId] or its parent has a lock, closed or not. */
    fun isLockable(categoryId: Long): Boolean = categoryId in locks || parents[categoryId]?.let { it in locks } == true

    /** The categories whose series are out of sight now. */
    val closed: Set<Long> by lazy { lockable.filterTo(HashSet(), ::isClosed) }

    /** The categories with a lock of their own or their parent's. */
    val lockable: Set<Long> by lazy {
        locks.keys + parents.filterValues { it in locks }.keys
    }

    /** Whether some hidden view is still closed, so revealing has something to show. */
    val hasClosedHidden: Boolean
        get() = locks.any { (id, lock) -> lock == ViewLock.Hidden && id !in unlocked }

    /** [unlocked] with [categoryId]'s lock opened. */
    fun unlock(categoryId: Long): Set<Long> = unlocked + categoryId

    /** [unlocked] with every hidden view's lock opened. */
    fun reveal(): Set<Long> = unlocked + locks.filterValues { it == ViewLock.Hidden }.keys

    /** [unlocked] with every lock over [categories] opened: their own and their parents'. */
    fun seriesUnlocked(categories: Collection<Long>): Set<Long> =
        unlocked + (categories + categories.mapNotNull(parents::get)).filter(locks::containsKey)

    companion object {
        /**
         * The series out of sight: each series in [memberships] (category ids by series id) with a category in
         * [categories]. A series in a closed view stays out of sight wherever else it is.
         */
        fun series(memberships: Map<Long, List<Long>>, categories: Set<Long>): Set<Long> {
            if (categories.isEmpty()) return emptySet()
            return memberships.filterTo(HashMap()) { (_, ids) -> ids.any(categories::contains) }.keys
        }
    }
}

/** What changing a view's own lock takes. */
enum class LockChange {
    /** Not without a screen lock on the device. */
    Refused,

    /** The device's lock, first. */
    Prompt,

    /** Nothing. */
    Allowed,
    ;

    companion object {
        /**
         * What changing a view's own lock from [own] to [lock] takes, [supported] whether the device has a screen lock:
         * locking or tightening needs one, taking a lock off or weakening it asks for it when there is one (else it
         * goes through: without a screen lock no lock can be kept).
         */
        fun of(supported: Boolean, own: ViewLock?, lock: ViewLock?): LockChange {
            val weaker = (own != null && lock == null) || (own == ViewLock.Hidden && lock == ViewLock.Locked)
            return when {
                weaker -> if (supported) Prompt else Allowed
                supported -> Allowed
                else -> Refused
            }
        }
    }
}

/**
 * Locked and hidden library views, in [NeiroTables.CategoryLock], and the views unlocked this session. A view
 * unlocks with the device's biometric or screen lock ([AuthenticatorUtil]); every view locks again when the app goes
 * to the background ([relock]). Publishes the series locked views keep out of sight to [HiddenSeries].
 */
@Inject
@SingleIn(AppScope::class)
class ViewLocks(
    private val db: NeiroDb,
    private val parents: CategoryParents,
) {
    private val unlocked = MutableStateFlow(emptySet<Long>())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Whether the app's own photo picker is up; the app going to the background for it doesn't lock the views. */
    @Volatile
    private var picking = false

    /** Whether the app went to the background while the photo picker was up. */
    @Volatile
    private var stoppedWhilePicking = false

    /** Each locked view's lock, now and after each change; a deleted category's goes with it. */
    fun observe(): Flow<Map<Long, ViewLock>> = callbackFlow {
        val listener = db.onMihonChange("category", NeiroTables.CategoryLock.name) { trySend(Unit) }
        send(Unit)
        awaitClose { listener.close() }
    }
        .conflate()
        .map { get() }
        .distinctUntilChanged()
        .flowOn(Dispatchers.IO)

    /** The lock state, for every screen that shows views; null until first read, the last read while reading fails. */
    private val stateFlow: StateFlow<LockState?> =
        combine(observe(), parents.observe(), unlocked) { locks, parents, unlocked ->
            LockState(locks, parents, unlocked)
        }
            .retryLogged("View locks unreadable")
            .stateIn(scope, SharingStarted.Eagerly, null)

    /** The lock state now and after each change, once read. */
    val state: Flow<LockState> = stateFlow.filterNotNull()

    /** The lock state as last read, with the views unlocked as of now; no locks until read. */
    val current: LockState
        get() = (stateFlow.value ?: LockState()).copy(unlocked = unlocked.value)

    /** Whether some view is unlocked for this session, now and after each change. */
    val anyOpen: Flow<Boolean> = unlocked.map { it.isNotEmpty() }.distinctUntilChanged()

    /** [categories] without the closed ones, again on each change of either; waits for the locks. */
    fun openCategories(categories: Flow<List<Category>>): Flow<List<Category>> =
        combine(categories, state) { list, lock -> list.filterNot { lock.isClosed(it.id) } }

    /** [items] without the categories closed now; only the default category while the locks are unread. */
    fun <T> openNow(items: List<T>, categoryId: (T) -> Long): List<T> {
        val lock = stateFlow.value?.copy(unlocked = unlocked.value) ?: return items.filter { categoryId(it) <= 0 }
        return items.filterNot { lock.isClosed(categoryId(it)) }
    }

    /** Each view's own lock. */
    suspend fun get(): Map<Long, ViewLock> = withContext(Dispatchers.IO) {
        db.query("SELECT category_id, hidden FROM $TABLE") {
            getLong(0)!! to if (getLong(1) == 1L) ViewLock.Hidden else ViewLock.Locked
        }.toMap()
    }

    /** Sets [categoryId]'s own lock; null takes it off. A user category only. */
    suspend fun set(categoryId: Long, lock: ViewLock?): Unit = withContext(Dispatchers.IO) {
        if (categoryId <= 0) return@withContext
        db.transaction {
            if (lock == null) {
                db.execute("DELETE FROM $TABLE WHERE category_id = ?", categoryId)
            } else if (db.queryOne("SELECT 1 FROM category WHERE id = ?", categoryId) { } != null) {
                insert(categoryId, lock)
            }
            db.changed(NeiroTables.CategoryLock)
        }
    }

    /**
     * Sets [categoryId]'s own lock from its menu in [activity], [title] naming the prompt. Locking needs a screen lock
     * on the device ([canLock]); taking a lock off or making it weaker asks for it when there is one. False, with a
     * toast when it says why, when nothing changed.
     */
    suspend fun change(activity: FragmentActivity, categoryId: Long, lock: ViewLock?, title: String): Boolean {
        when (LockChange.of(canLock(activity), get()[categoryId], lock)) {
            LockChange.Refused -> {
                activity.toast(MR.strings.neiro_view_lock_unavailable)
                return false
            }
            LockChange.Prompt -> if (!passes(activity, title)) return false
            LockChange.Allowed -> Unit
        }
        set(categoryId, lock)
        return true
    }

    private suspend fun insert(categoryId: Long, lock: ViewLock) {
        db.execute(
            "INSERT INTO $TABLE(category_id, hidden) VALUES (?, ?) " +
                "ON CONFLICT(category_id) DO UPDATE SET hidden = excluded.hidden",
            categoryId,
            if (lock == ViewLock.Hidden) 1L else 0L,
        )
    }

    /**
     * Gives [categoryId]'s children its lock where theirs is weaker or missing, before the category is deleted, so a
     * locked view's subviews stay locked without it. A child open this session stays open.
     */
    suspend fun carryLock(categoryId: Long): Unit = withContext(Dispatchers.IO) {
        val lock = if (categoryId > 0) get()[categoryId] else null
        lock ?: return@withContext
        val children = parents.get().filterValues { it == categoryId }.keys
        if (children.isEmpty()) return@withContext
        if (categoryId in unlocked.value) unlocked.update { it + children }
        db.transaction {
            val own = get()
            children.filter { child -> own[child].let { it == null || it < lock } }.forEach { insert(it, lock) }
            db.changed(NeiroTables.CategoryLock)
        }
    }

    /** Asks for the device's lock in [activity] and opens [categoryId]'s lock for the session; false when refused. */
    suspend fun unlock(activity: FragmentActivity, categoryId: Long, title: String): Boolean {
        if (!passes(activity, title)) return false
        opened(categoryId)
        return true
    }

    /** Opens [categoryId]'s lock for the session, the device's lock passed. */
    internal fun opened(categoryId: Long) {
        unlocked.update { current.copy(unlocked = it).unlock(categoryId) }
    }

    /** Asks for the device's lock in [activity] and shows the hidden views for the session; false when refused. */
    suspend fun reveal(activity: FragmentActivity, title: String): Boolean {
        if (!passes(activity, title)) return false
        revealed()
        return true
    }

    /** Opens every hidden view's lock for the session, the device's lock passed. */
    internal fun revealed() {
        unlocked.update { current.copy(unlocked = it).reveal() }
    }

    /**
     * Asks for the device's lock in [activity] and opens, for the session, every closed lock over the views holding
     * the series [mangaId]; false when refused.
     */
    suspend fun unlockSeries(activity: FragmentActivity, mangaId: Long, title: String): Boolean {
        val categories = withContext(Dispatchers.IO) {
            db.query("SELECT category_id FROM manga_category WHERE manga_id = ?", mangaId) { getLong(0)!! }
        }
        if (!passes(activity, title)) return false
        unlocked.update { current.copy(unlocked = it).seriesUnlocked(categories) }
        return true
    }

    /**
     * Whether the device's lock is passed in [activity]: refused, with a toast, without a screen lock (the prompt
     * would let anyone through), and refused when the app went to the background meanwhile, which locks every view.
     */
    private suspend fun passes(activity: FragmentActivity, title: String): Boolean {
        if (!canLock(activity)) {
            activity.toast(MR.strings.neiro_view_lock_unavailable)
            return false
        }
        if (!activity.askDeviceLock(title)) return false
        // Left during the prompt (it can outlive the app's foreground on older Android): nothing opens
        if (!ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            unlocked.value = emptySet()
            return false
        }
        return true
    }

    /**
     * Closes every view again: the app went to the background. While the app's own photo picker is up the views stay
     * open until it returns ([pickerReturned]).
     */
    fun relock() {
        if (picking) {
            stoppedWhilePicking = true
            return
        }
        unlocked.value = emptySet()
    }

    /** The app opens its photo picker: going to the background for it doesn't lock the views. */
    fun pickerLaunched() {
        stoppedWhilePicking = false
        picking = true
    }

    /**
     * The photo picker returned, [picked] or not: when the app went to the background meanwhile and nothing was
     * picked (the user may have left from the picker), the views lock as they would have.
     */
    fun pickerReturned(picked: Boolean) {
        picking = false
        if (stoppedWhilePicking && !picked) unlocked.value = emptySet()
        stoppedWhilePicking = false
    }

    /** Whether the device has a lock to unlock views with; without one, views can't be locked or unlocked. */
    fun canLock(context: Context): Boolean = context.isAuthenticationSupported()

    /**
     * Publishes the series locked views keep out of sight to [HiddenSeries] for the life of the process: none at once
     * while no view has a lock, else after reading which series the locked categories hold, again on each change.
     * While reading fails, what was published last stays and it tries again.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun publish() {
        state
            .transformLatest { lock ->
                if (lock.lockable.isEmpty()) {
                    emit(Published())
                    return@transformLatest
                }
                memberships(lock.lockable).collect { members ->
                    val hidden = LockState.series(members.categories, lock.closed)
                    emit(
                        Published(
                            hidden = hidden,
                            locked = LockState.series(members.categories, lock.lockable),
                            hiddenBySource = hidden.groupingBy { members.keys.getValue(it).source }.eachCount(),
                            hiddenKeys = hidden.mapTo(HashSet()) { members.keys.getValue(it) },
                        ),
                    )
                }
            }
            .distinctUntilChanged()
            .onEach { HiddenSeries.publish(it.hidden, it.locked, it.hiddenBySource, it.hiddenKeys) }
            .retryLogged("Hidden series unreadable")
            .launchIn(scope)
    }

    private data class Published(
        val hidden: Set<Long> = emptySet(),
        val locked: Set<Long> = emptySet(),
        val hiddenBySource: Map<Long, Int> = emptyMap(),
        val hiddenKeys: Set<SeriesKey> = emptySet(),
    )

    private class Member(val mangaId: Long, val categoryId: Long, val key: SeriesKey)

    /** The library series in some of a set of categories: their categories there, and their sources and urls. */
    private data class Members(val categories: Map<Long, List<Long>>, val keys: Map<Long, SeriesKey>)

    /**
     * The library series in [categories], now and after each change: at once when a series joins or leaves a category,
     * at most once a [FAVORITE_SAMPLE] for the series table (a series leaving or joining the library), which the
     * library update writes to all the time.
     */
    @OptIn(FlowPreview::class)
    private fun memberships(categories: Set<Long>): Flow<Members> = merge(
        changes("manga_category"),
        changes("manga").drop(1).sample(FAVORITE_SAMPLE),
    )
        .conflate()
        .mapLatest {
            val ids = categories.joinToString(",")
            val rows = db.query(
                "SELECT mc.manga_id, mc.category_id, m.source_id, m.remote_url FROM manga_category mc " +
                    "JOIN manga m ON m.id = mc.manga_id " +
                    "WHERE m.user_favorite_at IS NOT NULL AND mc.category_id IN ($ids)",
            ) { Member(getLong(0)!!, getLong(1)!!, SeriesKey(getLong(2)!!, getString(3)!!)) }
            Members(
                categories = rows.groupBy({ it.mangaId }, { it.categoryId }),
                keys = rows.associate { it.mangaId to it.key },
            )
        }
        .distinctUntilChanged()

    /** A signal now and after each change of the Mihon table [table]. */
    private fun changes(table: String): Flow<Unit> = callbackFlow {
        val listener = db.onMihonChange(table) { trySend(Unit) }
        send(Unit)
        awaitClose { listener.close() }
    }.conflate()

    /** Logs a failure and tries again after a pause, longer each time, keeping what was emitted last. */
    private fun <T> Flow<T>.retryLogged(message: String): Flow<T> = retryWhen { e, attempt ->
        logcat(LogPriority.ERROR, e) { message }
        delay(RETRY_PAUSE * (1 shl attempt.coerceAtMost(5L).toInt()))
        true
    }

    /** Sets each backed-up category's [BackupCategory.neiroLock] from its [BackupCategory.id]. */
    suspend fun fillBackup(backups: List<BackupCategory>) {
        val locks = get()
        backups.forEach { backup ->
            backup.neiroLock = when (locks[backup.id]) {
                ViewLock.Locked -> BACKUP_LOCKED
                ViewLock.Hidden -> BACKUP_HIDDEN
                null -> null
            }
        }
    }

    /** Locks the restored categories [backups] lock, by name, after Mihon restored the categories. */
    suspend fun restore(backups: List<BackupCategory>) {
        val locked = backups.filter { it.neiroLock != null }
        if (locked.isEmpty()) return
        db.transaction {
            // Mihon matches categories by name, the last in order on a duplicate (associateBy in MangaRestorer)
            val ids = db.query("SELECT id, name FROM category WHERE id > 0 ORDER BY `order`") {
                getString(1)!! to getLong(0)!!
            }.toMap()
            locked.forEach { backup ->
                val id = ids[backup.name] ?: return@forEach
                // A restore never opens a lock: a stronger one already there stays
                val lock = if (backup.neiroLock == BACKUP_HIDDEN) ViewLock.Hidden else ViewLock.Locked
                val existing = db.queryOne("SELECT hidden FROM $TABLE WHERE category_id = ?", id) { getLong(0)!! }
                if (existing == 1L) return@forEach
                insert(id, lock)
            }
            db.changed(NeiroTables.CategoryLock)
        }
    }

    companion object {
        private const val TABLE = "neiro_category_lock"
        private val FAVORITE_SAMPLE = 1.seconds
        private val RETRY_PAUSE = 1.seconds
        const val BACKUP_LOCKED = 1
        const val BACKUP_HIDDEN = 2

        /** [choices] without the categories closed now, for the category pickers. */
        fun openChoices(choices: List<CheckboxState<Category>>): List<CheckboxState<Category>> =
            instance.openNow(choices) { it.value.id }

        val instance: ViewLocks by lazy { Injekt.get<Application>().metroGraph<ViewLocksGraph>().viewLocks }
    }
}

@ContributesTo(AppScope::class)
interface ViewLocksGraph {
    val viewLocks: ViewLocks
}
