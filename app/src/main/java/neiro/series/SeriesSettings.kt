package neiro.series

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager
import androidx.work.WorkManager
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import eu.kanade.tachiyomi.data.backup.restore.BackupRestoreWorker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import logcat.LogPriority
import neiro.data.db.NeiroDb
import neiro.data.db.NeiroTables
import neiro.library.SeriesKey
import neiro.series.SeriesSettingStore.OfLinked
import neiro.series.SeriesSettingStore.Pin
import neiro.track.MatchedLinks
import tachiyomi.core.common.preference.AndroidPreferenceStore
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.model.Manga
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Each series' own Neiro settings, in [NeiroTables.SeriesSetting]: a setting goes with its series (Clear database
 * included) and follows it when a source migrator moves it.
 *
 * Reads are synchronous, from a copy in memory. [preload] loads it at app start; a read before that finishes waits for
 * it, like a first SharedPreferences read. The load also imports settings that are still in the app preferences
 * ([SeriesSettingsImport]: older builds, restored backups) and, unless a restore is running, drops rows whose series
 * isn't in the database: a restore writes the settings before their series, so those of series that never arrived stay
 * until then, and the setup's own sweep doesn't run on a normal open. A failed load is logged and tried again at the
 * next read. Writes change the copy at once and reach the table in order in the background, like
 * `SharedPreferences.apply`; [flush] waits for them. The copy is read again when the table's triggers changed it (a
 * series deleted or moved, [NeiroDb.generation]) and after a preference that holds series settings arrives (a restore).
 *
 * [flush], [setNow] and [allForBackup] wait for the table's writes, and a read may wait for the load, which needs the
 * database, so none of them may be called inside a database transaction. [copy] can.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<SeriesSettingStore>())
class SeriesSettings internal constructor(
    private val db: NeiroDb,
    private val preferences: SharedPreferences,
    private val scope: CoroutineScope,
    private val isRestoring: suspend () -> Boolean,
    private val flushTimeout: Duration = FLUSH_TIMEOUT,
) : SeriesSettingStore {

    @Inject
    constructor(db: NeiroDb, context: Context) : this(
        db = db,
        preferences = PreferenceManager.getDefaultSharedPreferences(context),
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
        isRestoring = { BackupRestoreWorker.isRunning(WorkManager.getInstance(context)) },
    )

    /** One setting of one series. */
    data class Slot(val key: SeriesKey, val name: String)

    /** A write not yet in the table; null deletes. Compared by identity. */
    private class Pending(val value: String?)

    private sealed interface Op {
        class Write(val slot: Slot, val pending: Pending, val done: CompletableDeferred<Unit>?) : Op
        data object Reload : Op
        data object Import : Op
        class Barrier(val done: CompletableDeferred<Unit>) : Op
        class Update(val block: suspend (NeiroDb) -> Unit, val done: CompletableDeferred<Unit>) : Op
    }

    /** Held by the load and by each queued operation, so a write lands either before a load reads or in its copy. */
    private val state = Mutex()

    /** The table's rows as of the last write or reload; replaced whole by a reload. */
    @Volatile
    private var saved: ConcurrentHashMap<Slot, String>? = null

    /** The table's [NeiroDb.generation] when [saved] was read. */
    private var generation = 0L
    private val pending = ConcurrentHashMap<Slot, Pending>()
    private val ops = Channel<Op>(Channel.UNLIMITED)
    private val reloadQueued = AtomicBoolean(false)
    private val importQueued = AtomicBoolean(false)
    private val version = MutableStateFlow(0L)

    /** How often the table was read into the copy. */
    @Volatile
    internal var reads = 0
        private set

    // SharedPreferences holds its listeners weakly
    private val preferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key != null && SeriesSettingsImport.handles(key)) queue(importQueued, Op.Import)
    }

    init {
        // Before the first load: a series settings preference written while it imports is imported after it
        preferences.registerOnSharedPreferenceChangeListener(preferenceListener)
        db.onMihonChange("manga") { queue(reloadQueued, Op.Reload) }
        scope.launch { work() }
    }

    /** Loads the copy in the background, so the first read doesn't wait. */
    fun preload() {
        scope.launch {
            try {
                load()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e) { "Series settings: load failed" }
            }
        }
    }

    /** The value of [name] for [key], or null when the series has none. */
    override fun get(key: SeriesKey, name: String): String? {
        val slot = Slot(key, name)
        // Pending first: a write that completes in between is in the copy read after
        pending[slot]?.let { return it.value }
        return loaded()[slot]
    }

    /** Sets [name] of [key] to [value]; null removes it. Kept only while the series is in the database. */
    override fun set(key: SeriesKey, name: String, value: String?) {
        enqueue(Slot(key, name), value, done = null)
    }

    /**
     * [set], returning once the value is in the table; throws what failed the write. Must not be called inside a
     * database transaction.
     */
    override suspend fun setNow(key: SeriesKey, name: String, value: String?) {
        val done = CompletableDeferred<Unit>()
        enqueue(Slot(key, name), value, done)
        done.await()
    }

    private fun enqueue(slot: Slot, value: String?, done: CompletableDeferred<Unit>?) {
        val write = Pending(value)
        pending[slot] = write
        version.update { it + 1 }
        ops.trySend(Op.Write(slot, write, done))
    }

    /**
     * Changes many series' settings at once: runs [block]'s statements on [NeiroTables.SeriesSetting] in one
     * transaction, after the writes queued before it, then reads the table into the copy again. Returns once the
     * transaction committed, also when the caller is cancelled meanwhile, since the update runs either way. Throws what
     * failed the transaction, which then changed nothing. Must not be called inside a database transaction.
     */
    suspend fun update(block: suspend (NeiroDb) -> Unit) {
        val done = CompletableDeferred<Unit>()
        ops.send(Op.Update(block, done))
        withContext(NonCancellable) { done.await() }
    }

    /**
     * Gives [to] what [join] makes of its own [name] and the one [from] has, which is that one if not said. It never
     * waits for the copy in memory, so it can be part of a database transaction: once that is over the copy has it, and
     * is read again in the background. What [to] has already isn't written.
     */
    override suspend fun copy(
        from: SeriesKey,
        to: SeriesKey,
        name: String,
        join: (own: String?, its: String?) -> String?,
    ) {
        val own = stored(Slot(to, name))
        val value = join(own, stored(Slot(from, name)))
        if (value == own) return
        db.execute(DELETE, to.source, to.url, name)
        if (value != null) db.execute(INSERT, to.source, to.url, name, value)
        db.afterCommit {
            saved?.let { if (value != null) it[Slot(to, name)] = value else it.remove(Slot(to, name)) }
            ops.trySend(Op.Update({}, CompletableDeferred()))
        }
    }

    /** A transaction that fails is logged. */
    override suspend fun changeDefault(
        manga: Manga,
        name: String,
        applyToExisting: Boolean,
        commitDefault: () -> Boolean,
        restoreDefault: () -> Unit,
        pins: List<Pin>,
        following: String?,
    ) {
        val (source, url) = SeriesKey.of(manga)
        var defaultSet = false
        withContext(NonCancellable) {
            try {
                update { db ->
                    db.execute(DELETE, source, url, name)
                    if (applyToExisting) {
                        db.execute(DELETE_LIBRARY, name)
                    } else {
                        pins.forEach { db.execute(PIN_LIBRARY, name, it.value, source, url, it.mask, it.flags) }
                    }
                    if (following != null) db.execute(DELETE_FOLLOWING, name, following)
                    // Last and on disk before the commit, so a kill can't keep one without the other
                    defaultSet = true
                    check(commitDefault()) { "Series setting $name: the default wasn't written" }
                }
            } catch (_: Exception) {
                // The transaction rolled back; a failed commit still changed the value in memory
                if (defaultSet) restoreDefault()
            }
        }
    }

    override suspend fun ofLinked(name: String): List<OfLinked> = db.query(OF_LINKED, name) {
        OfLinked(getString(0)!!, mangaId = getLong(1)!!, trackerId = getLong(2)!!, remoteId = getLong(3)!!)
    }

    /** What [slot] has in the table, or is about to. */
    private suspend fun stored(slot: Slot): String? {
        pending[slot]?.let { return it.value }
        return db.queryOne(VALUE, slot.key.source, slot.key.url, slot.name) { getString(0) }
    }

    override fun <T> preference(
        key: SeriesKey,
        name: String,
        default: T,
        encode: (T) -> String?,
        decode: (String) -> T,
    ): Preference<T> = SettingPreference(Slot(key, name), default, encode, decode)

    /** Emits at once and after every change of any setting. */
    override fun changes(): Flow<Unit> = version.map { }

    /** Every setting, as it reads now. */
    fun all(): Map<Slot, String> {
        val writes = HashMap(pending)
        val all = HashMap(loaded())
        writes.forEach { (slot, write) -> if (write.value == null) all.remove(slot) else all[slot] = write.value }
        return all
    }

    /**
     * Every setting in the table once the queued writes and any import waiting in the app preferences are done, for a
     * backup. Throws when they don't finish within the flush timeout or the table can't be read. Must not be called
     * inside a database transaction.
     */
    fun allForBackup(): Map<Slot, String> = runBlocking {
        queue(importQueued, Op.Import)
        withTimeoutOrNull(flushTimeout) { flush() }
            ?: throw IllegalStateException("Series settings: queued writes not done after $flushTimeout")
        read()
    }

    /**
     * Returns once everything queued so far has reached the table (or failed, logged). Must not be called inside a
     * database transaction.
     */
    override suspend fun flush() {
        val done = CompletableDeferred<Unit>()
        ops.send(Op.Barrier(done))
        done.await()
    }

    /**
     * [flush] for the main thread when the app goes to the background, waiting at most [timeout]. Returns at once when
     * no write is queued, so it never waits behind a load, an import, a reload or an [update].
     */
    fun flushBlocking(timeout: Duration) {
        // A write is pending from before it is queued until it is in the table
        if (pending.isEmpty()) return
        runBlocking {
            if (withTimeoutOrNull(timeout) { flush() } == null) {
                logcat(LogPriority.WARN) { "Series settings: writes still queued after $timeout" }
            }
        }
    }

    private fun queue(flag: AtomicBoolean, op: Op) {
        if (flag.compareAndSet(false, true)) ops.trySend(op)
    }

    /** The copy; while it can't be loaded, logs and returns nothing, trying again at the next call. */
    private fun loaded(): Map<Slot, String> {
        saved?.let { return it }
        return try {
            runBlocking { load() }
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Series settings: load failed" }
            emptyMap()
        }
    }

    @IgnorableReturnValue
    private suspend fun load(): ConcurrentHashMap<Slot, String> {
        saved?.let { return it }
        return state.withLock {
            saved ?: run {
                guarded("import") { import() }
                // A restore brings settings before their series, and setup sweeps only after Mihon migrated or a
                // failure, not on a normal open: drop the rows whose series never came, unless a restore is running
                guarded("sweep") { if (!isRestoring()) db.execute(SWEEP) }
                val rows = reread()
                // A series settings preference that arrived while this ran
                queue(importQueued, Op.Import)
                rows
            }
        }
    }

    /** Runs the queued operations in order; only the scope's cancellation ends it. */
    private suspend fun work() {
        for (op in ops) {
            try {
                state.withLock { run(op) }
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
                logcat(LogPriority.ERROR, e) { "Series settings: ${op::class.simpleName} failed" }
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e) { "Series settings: ${op::class.simpleName} failed" }
            }
        }
    }

    private suspend fun run(op: Op) {
        when (op) {
            is Op.Write -> try {
                write(op.slot, op.pending.value)
                op.done?.complete(Unit)
            } catch (e: Exception) {
                op.done?.completeExceptionally(e)
                // Logged by the caller: the setting reads as before the write
                throw e
            } finally {
                pending.remove(op.slot, op.pending)
                version.update { it + 1 }
            }

            Op.Reload -> {
                reloadQueued.set(false)
                // Mihon writes series all the time; only a change the triggers made to the table needs a read
                if (saved != null && db.generation(NeiroTables.SeriesSetting) != generation) reread()
            }

            Op.Import -> {
                importQueued.set(false)
                if (import() && saved != null) reread()
            }

            is Op.Barrier -> op.done.complete(Unit)

            is Op.Update -> {
                try {
                    db.transaction { op.block(db) }
                } catch (e: Exception) {
                    op.done.completeExceptionally(e)
                    throw e
                }
                try {
                    // Not loaded yet: the load reads it
                    if (saved != null) reread()
                } catch (e: Exception) {
                    if (e is CancellationException) currentCoroutineContext().ensureActive()
                    // The update is in the table; the next read loads it
                    logcat(LogPriority.ERROR, e) { "Series settings: read after an update failed" }
                    saved = null
                    version.update { it + 1 }
                } finally {
                    op.done.complete(Unit)
                }
            }
        }
    }

    private suspend fun write(slot: Slot, value: String?) {
        val (source, url) = slot.key
        // A series already gone keeps nothing
        val kept = value != null && db.execute(UPSERT, source, url, slot.name, value, source, url) > 0
        if (value == null) db.execute(DELETE, source, url, slot.name)
        saved?.let { if (kept) it[slot] = value else it.remove(slot) }
    }

    /** Reads the table into [saved] with its [generation]; throws what fails, leaving both as they were. */
    @IgnorableReturnValue
    private suspend fun reread(): ConcurrentHashMap<Slot, String> {
        val (now, rows) = db.transaction { db.generation(NeiroTables.SeriesSetting) to read() }
        generation = now
        saved = rows
        reads++
        version.update { it + 1 }
        return rows
    }

    private suspend fun read() = db.query("SELECT source_id, url, name, value FROM neiro_series_setting") {
        Slot(SeriesKey(getLong(0)!!, getString(1)!!), getString(2)!!) to getString(3)!!
    }.toMap(ConcurrentHashMap())

    /** Moves the settings in the app preferences into the table; true when there were any. */
    private suspend fun import(): Boolean {
        val store = AndroidPreferenceStore(preferences)
        SeriesSettingsImport.migrateLegacy(store)
        val values = store.getAll()
        val plan = SeriesSettingsImport.plan(values)
        if (plan.keys.isEmpty()) return false
        db.transaction {
            plan.rows.forEach { row ->
                val value = if (row.name in SeriesSettingsImport.UNION) {
                    val old = db.queryOne(VALUE, row.key.source, row.key.url, row.name) { getString(0) }
                    StoredSet.union(old, row.value)
                } else {
                    row.value
                }
                db.execute(INSERT, row.key.source, row.key.url, row.name, value)
            }
        }
        // A key a restore wrote again meanwhile stays for the next import
        val now = preferences.all
        val editor = preferences.edit()
        plan.keys.forEach { key -> if (now[key] == values[key]) editor.remove(key) }
        editor.apply()
        logcat { "Imported ${plan.rows.size} series settings from ${plan.keys.size} preferences" }
        return true
    }

    @IgnorableReturnValue
    private suspend fun <T> guarded(what: String, block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        logcat(LogPriority.ERROR, e) { "Series settings: $what failed" }
        null
    }

    private inner class SettingPreference<T>(
        private val slot: Slot,
        private val default: T,
        private val encode: (T) -> String?,
        private val decode: (String) -> T,
    ) : Preference<T> {
        override fun key() = "${slot.name}_${slot.key.source}_${slot.key.url}"

        override fun get(): T = get(slot.key, slot.name)?.let(decode) ?: default

        override fun set(value: T) = set(slot.key, slot.name, encode(value))

        override fun isSet() = get(slot.key, slot.name) != null

        override fun delete() = set(slot.key, slot.name, null)

        override fun defaultValue() = default

        override fun changes(): Flow<T> = version.map { get() }.distinctUntilChanged()

        override fun stateIn(scope: CoroutineScope): StateFlow<T> =
            changes().stateIn(scope, SharingStarted.Eagerly, get())
    }

    companion object {
        const val UPLOADS_MODE = "uploads_mode"
        const val UPLOADS_GROUP_ORDER = "uploads_group_order"
        const val UPLOADS_SEEDED = "uploads_seeded"
        const val UPLOADS_PICKS = "uploads_picks"
        const val CHAPTER_THUMBNAILS = "chapter_thumbnails"
        const val CHAPTER_LANGUAGE_DISPLAY = "chapter_language_display"
        const val CHAPTER_LANGUAGES_HIDDEN = "chapter_languages_hidden"
        const val UNMATCHED_DISMISSED = "unmatched_dismissed"
        const val HOME_HIDDEN = "home_hidden"
        const val CHAPTERS_FROM_PLACE = "chapters_from_place"
        const val CHAPTERS_LOCKED = "chapters_locked"
        const val PAGE_SHAPE = "page_shape"
        const val TRACKERS_UNLINKED = "trackers_unlinked"
        const val TRACKERS_MATCHED = MatchedLinks.TRACKERS_MATCHED
        const val TRACKING_ASKED = "tracking_asked"
        const val TRACKING_SCORE = "tracking_score"

        /** How long [allForBackup] waits for the queued writes. */
        val FLUSH_TIMEOUT = 30.seconds

        private const val VALUE = "SELECT value FROM neiro_series_setting WHERE source_id = ? AND url = ? AND name = ?"
        private const val INSERT =
            "INSERT OR REPLACE INTO neiro_series_setting(source_id, url, name, value) VALUES (?, ?, ?, ?)"
        private const val DELETE = "DELETE FROM neiro_series_setting WHERE source_id = ? AND url = ? AND name = ?"
        private const val UPSERT = """
            INSERT OR REPLACE INTO neiro_series_setting(source_id, url, name, value)
            SELECT ?, ?, ?, ? WHERE EXISTS (SELECT 1 FROM manga WHERE source_id = ? AND remote_url = ?)
        """
        private const val DELETE_LIBRARY = """
            DELETE FROM neiro_series_setting WHERE name = ? AND EXISTS (
                SELECT 1 FROM manga
                WHERE manga.source_id = neiro_series_setting.source_id AND manga.remote_url = neiro_series_setting.url
                    AND manga.user_favorite_at IS NOT NULL
            )
        """

        /** Library series without a choice, other than the one given, whose flags are those given get the choice given. */
        private const val PIN_LIBRARY = """
            INSERT OR IGNORE INTO neiro_series_setting(source_id, url, name, value)
            SELECT source_id, remote_url, ?, ? FROM manga
            WHERE user_favorite_at IS NOT NULL AND NOT (source_id = ? AND remote_url = ?)
                AND user_chapter_flags & ? = ?
        """
        private const val DELETE_FOLLOWING = "DELETE FROM neiro_series_setting WHERE name = ? AND value = ?"
        private const val OF_LINKED = """
            SELECT s.value, t.manga_id, t.tracker_id, t.remote_id FROM neiro_series_setting s
            JOIN manga m ON m.source_id = s.source_id AND m.remote_url = s.url
            JOIN manga_track t ON t.manga_id = m.id
            WHERE s.name = ?
        """
        private const val SWEEP = """
            DELETE FROM neiro_series_setting WHERE NOT EXISTS (
                SELECT 1 FROM manga
                WHERE manga.source_id = neiro_series_setting.source_id AND manga.remote_url = neiro_series_setting.url
            )
        """
    }
}

@ContributesTo(AppScope::class)
interface SeriesSettingsGraph {
    val seriesSettings: SeriesSettings
}
