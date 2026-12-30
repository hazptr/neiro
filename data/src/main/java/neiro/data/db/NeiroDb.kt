package neiro.data.db

import app.cash.sqldelight.Query
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.data.Database

/**
 * Neiro's access to Mihon's database, for the tables in [NeiroTables]. Statements, transactions and [generation] wait
 * for [ready]; the change notifications and listeners don't touch the database and don't wait. Statements that write a
 * [Ref.Parent]'s table with `REPLACE` are refused with [IllegalArgumentException] (see [NeiroSchema]).
 */
@Inject
@SingleIn(AppScope::class)
class NeiroDb(private val driver: SqlDriver, private val database: Database) : NeiroSql {

    private val sql = DriverSql(driver)
    private val setup = Mutex()

    @Volatile
    private var isReady = false

    /** The lazy setup's failure; it is tried once per instance, so per process in the app. */
    private var failure: Throwable? = null

    /**
     * Returns once [NeiroTables] are set up: at once when [NeiroSchema.onOpen] did it, otherwise after this instance
     * ran the setup (one caller at a time). A failed setup is logged and thrown, then rethrown by every later call
     * without trying again. Throws [IllegalStateException] when the setup is still to run and the caller is inside a
     * transaction.
     */
    suspend fun ready() {
        if (isReady) return
        // The database's first statement runs Mihon's open and with it onOpen
        sql.queryOne("SELECT 1") { }
        if (NeiroSchema.opened) {
            isReady = true
            return
        }
        check(driver.currentTransaction() == null) { "Neiro tables aren't set up; first use inside a transaction" }
        setup.withLock {
            if (isReady) return
            failure?.let { throw IllegalStateException("Neiro tables setup failed earlier", it) }
            try {
                NeiroSchema.app.setup(driver)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                logcat(LogPriority.ERROR, e) { "Neiro tables setup failed" }
                NeiroSchema.uncovered(driver)
                failure = e
                throw e
            }
            isReady = true
        }
    }

    @IgnorableReturnValue
    override suspend fun execute(sql: String, vararg args: Any?): Long {
        NeiroSchema.app.requireNoReplace(sql)
        ready()
        return this.sql.execute(sql, *args)
    }

    override suspend fun <T> query(sql: String, vararg args: Any?, row: SqlCursor.() -> T): List<T> {
        NeiroSchema.app.requireNoReplace(sql)
        ready()
        return this.sql.query(sql, *args, row = row)
    }

    override suspend fun <T> queryOne(sql: String, vararg args: Any?, row: SqlCursor.() -> T): T? {
        NeiroSchema.app.requireNoReplace(sql)
        ready()
        return this.sql.queryOne(sql, *args, row = row)
    }

    /**
     * Runs [block] in a transaction of Mihon's database, joining the caller's when there is one. Throws too when it was
     * rolled back for a failed transaction in it that [block] kept to itself. SQLDelight forgets that one, and commits
     * the rest, once another in it has succeeded: what is to be all or nothing mustn't keep its failures to itself.
     */
    suspend fun <R> transaction(block: suspend () -> R): R {
        ready()
        var isUndone = false
        val result = database.transactionWithResult {
            afterRollback { isUndone = true }
            block()
        }
        check(!isUndone) { "A part of the transaction failed" }
        return result
    }

    /**
     * A number that moves whenever [table]'s triggers change its rows (a series, chapter or category deleted, a
     * series moved, a parent row deleted) and stays put otherwise; Neiro's own statements on [table] don't move it.
     * Compare values for equality only. Runs in a transaction, joining the caller's when there is one.
     */
    suspend fun generation(table: NeiroTable): Long = transaction {
        // The counter is TEMP, so only the writer, which runs every transaction, sees it
        sql.queryOne(
            "SELECT generation FROM temp.${NeiroSchema.GENERATIONS} WHERE table_name = ?",
            table.name,
        ) { getLong(0)!! } ?: 0L
    }

    /**
     * Tells [changes] collectors of [tables] that they changed. Called on the thread of an open transaction, it waits
     * for the transaction to commit and is dropped on a rollback; called anywhere else, it notifies at once.
     */
    fun changed(vararg tables: NeiroTable) = notify(tables.map { it.name }.toTypedArray())

    /**
     * Tells Mihon's queries on [tables] (`manga`, `chapter`, ...) that a statement of Neiro's changed them, with the
     * same timing as [changed].
     */
    fun mihonChanged(vararg tables: String) = notify(arrayOf(*tables))

    private fun notify(names: Array<String>) = afterCommit { driver.notifyListeners(*names) }

    /** Runs [block] once the caller's transaction is committed, never if it is rolled back; at once without one. */
    fun afterCommit(block: () -> Unit) {
        val transaction = driver.currentTransaction()
        if (transaction != null) transaction.afterCommit(block) else block()
    }

    /**
     * Calls [listener] whenever Mihon's queries on [tables] are told of a change (after Mihon's writes and
     * [mihonChanged]), on the notifying thread, until the returned handle is closed. Keep [listener] short.
     */
    fun onMihonChange(vararg tables: String, listener: () -> Unit): AutoCloseable {
        val names = arrayOf(*tables)
        val queryListener = Query.Listener { listener() }
        driver.addListener(*names, listener = queryListener)
        return AutoCloseable { driver.removeListener(*names, listener = queryListener) }
    }

    /** Emits at once and whenever Mihon's queries on [tables] are told of a change ([onMihonChange]); bursts conflate. */
    fun followed(vararg tables: String): Flow<Unit> = callbackFlow {
        // In place before the first signal, so no write between them goes unseen
        val listener = onMihonChange(*tables) { trySend(Unit) }
        trySend(Unit)
        awaitClose { listener.close() }
    }.conflate()

    /** Emits after each [changed] call naming one of [tables], not on collection; bursts may conflate. */
    fun changes(vararg tables: NeiroTable): Flow<Unit> = callbackFlow {
        val names = tables.map { it.name }.toTypedArray()
        val listener = Query.Listener { trySend(Unit) }
        driver.addListener(*names, listener = listener)
        awaitClose { driver.removeListener(*names, listener = listener) }
    }.conflate()
}
