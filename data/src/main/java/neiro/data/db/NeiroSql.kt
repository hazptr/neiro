package neiro.data.db

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement

/**
 * Plain SQL on Mihon's database. `args` bind to the statement's `?` in order; each is null, [String], [Long], [Int],
 * [Boolean], [Double] or [ByteArray], anything else throws [IllegalArgumentException].
 */
interface NeiroSql {
    /** Runs [sql]; returns the number of rows it changed. */
    @IgnorableReturnValue
    suspend fun execute(sql: String, vararg args: Any?): Long

    /** Runs [sql]; returns [row] of each result row, in order. */
    suspend fun <T> query(sql: String, vararg args: Any?, row: SqlCursor.() -> T): List<T>

    /** Runs [sql]; returns [row] of the first result row, null when there is none. */
    suspend fun <T> queryOne(sql: String, vararg args: Any?, row: SqlCursor.() -> T): T?
}

internal class DriverSql(private val driver: SqlDriver) : NeiroSql {

    override suspend fun execute(sql: String, vararg args: Any?): Long =
        driver.execute(null, sql, args.size, binder(args)).await()

    override suspend fun <T> query(sql: String, vararg args: Any?, row: SqlCursor.() -> T): List<T> =
        driver.executeQuery(
            null,
            sql,
            { cursor ->
                val rows = mutableListOf<T>()
                while (cursor.next().value) rows += cursor.row()
                QueryResult.Value(rows)
            },
            args.size,
            binder(args),
        ).await()

    override suspend fun <T> queryOne(sql: String, vararg args: Any?, row: SqlCursor.() -> T): T? =
        driver.executeQuery(
            null,
            sql,
            { cursor -> QueryResult.Value(if (cursor.next().value) cursor.row() else null) },
            args.size,
            binder(args),
        ).await()

    private fun binder(args: Array<out Any?>): (SqlPreparedStatement.() -> Unit)? {
        if (args.isEmpty()) return null
        args.forEach { arg ->
            require(arg == null || arg::class in BINDABLE) { "Can't bind ${arg!!::class.simpleName}" }
        }
        return {
            args.forEachIndexed { index, arg ->
                when (arg) {
                    null -> bindString(index, null)
                    is String -> bindString(index, arg)
                    is Long -> bindLong(index, arg)
                    is Int -> bindLong(index, arg.toLong())
                    is Boolean -> bindBoolean(index, arg)
                    is Double -> bindDouble(index, arg)
                    is ByteArray -> bindBytes(index, arg)
                    else -> error("Unreachable")
                }
            }
        }
    }

    private companion object {
        val BINDABLE = setOf(String::class, Long::class, Int::class, Boolean::class, Double::class, ByteArray::class)
    }
}
