package neiro.data.db

import app.cash.sqldelight.SuspendingTransacterImpl
import app.cash.sqldelight.db.SqlDriver
import kotlinx.coroutines.CancellationException
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat

/**
 * Creates and keeps [tables] in Mihon's database: drops the [legacy] tables, creates or renews each table by its
 * version, makes triggers on each [Ref]'s target table that delete (or, for [Ref.MangaKey], re-key) the rows pointing
 * at a row that goes, and deletes rows already pointing at nothing when writes may have happened without them.
 *
 * The triggers are `TEMP`: they live on the connection [setup] runs on, the driver's one writer, and never in the
 * database file, so no Mihon migration ever meets one. Rows a migration orphaned are deleted at the next setup, which
 * sees Mihon's `user_version` changed. Triggers named `neiro_%` in the file (earlier builds) or that no declaration
 * makes are dropped. Each trigger that changes a table's rows also counts that in a `TEMP` table, [NeiroDb.generation].
 *
 * A table that is a [Ref.Parent] of another is never written with `REPLACE` (`INSERT OR REPLACE`, `REPLACE INTO`,
 * `UPDATE OR REPLACE`, `ON CONFLICT REPLACE`): the rows `REPLACE` deletes don't fire delete triggers while
 * `recursive_triggers` is off, so the child rows would stay pointing at nothing. Upsert instead
 * (`ON CONFLICT ... DO UPDATE`). [NeiroDb] refuses such statements, and a table with a [Ref.MangaKey] (whose move
 * trigger is an `UPDATE OR REPLACE`) or an `ON CONFLICT REPLACE` clause can't be a parent.
 *
 * A table whose [Ref.Parent] was created or renewed counts as renewed too, so its rows pointing at the parent's dropped
 * or migrated rows are swept: a [NewVersion.Recreate] drops the parent without firing its children's delete triggers.
 *
 * Each table is set up on its own: one whose migration throws or that lacks a ref's column (its own, or the target's
 * in `manga`, `chapter`, `category` or the parent) is skipped with its [Ref.Parent] children and logged, left as it was with its
 * triggers. Last, setup compiles the deletes and updates that fire the triggers (`EXPLAIN`) and throws when one fails,
 * so a trigger naming something missing never stays to break Mihon's deletes.
 */
class NeiroSchema(
    private val tables: List<NeiroTable>,
    private val legacy: List<String> = emptyList(),
) {
    init {
        val names = tables.map { it.name }
        require(names.toSet().size == names.size) { "Neiro tables declared twice: $names" }
        require(VERSIONS !in names && GENERATIONS !in names) { "Neiro tables use a reserved name: $names" }
        require(legacy.none { it == VERSIONS || it == GENERATIONS || it in names }) { "Neiro legacy tables: $legacy" }
        legacy.forEach { require(it.startsWith("neiro_") && IDENTIFIER.matches(it)) { "Neiro legacy table: $it" } }
        tables.forEachIndexed { index, table ->
            table.refs.filterIsInstance<Ref.Parent>().forEach { ref ->
                require(tables.indexOf(ref.table) in 0..<index) {
                    "${table.name}: parent ${ref.table.name} comes first"
                }
                // A parent is never written with REPLACE: its MangaKey move trigger and conflict clauses would
                require(ref.table.refs.none { it is Ref.MangaKey }) {
                    "${table.name}: parent ${ref.table.name} has a MangaKey ref"
                }
                require(!CONFLICT_REPLACE.containsMatchIn(ref.table.create)) {
                    "${table.name}: parent ${ref.table.name} declares ON CONFLICT REPLACE"
                }
            }
        }
    }

    /** The tables some table has a [Ref.Parent] on: never written with `REPLACE`. */
    val parents: Set<String> =
        tables.flatMap { table -> table.refs.filterIsInstance<Ref.Parent>().map { it.table.name } }.toSet()

    /**
     * Throws [IllegalArgumentException] when [sql] writes one of [parents] with `REPLACE`, which would leave their
     * children's rows behind.
     */
    fun requireNoReplace(sql: String) {
        if (parents.isEmpty() || !sql.contains("REPLACE", ignoreCase = true)) return
        REPLACE_WRITE.findAll(sql).forEach { match ->
            val target = match.groupValues[1].lowercase()
            require(parents.none { it.equals(target, ignoreCase = true) }) {
                "$target is a parent table: upsert it, never REPLACE (its children's delete triggers wouldn't fire)"
            }
        }
    }

    /**
     * Runs the setup on [driver] in one transaction; throws what fails, leaving the database as it was. Writes only
     * what changed: a second setup on an unchanged database writes nothing.
     */
    suspend fun setup(driver: SqlDriver) {
        val sql = DriverSql(driver)
        object : SuspendingTransacterImpl(driver) {}.transaction { sql.setUp() }
    }

    private suspend fun NeiroSql.setUp() {
        execute("CREATE TABLE IF NOT EXISTS $VERSIONS(name TEXT NOT NULL PRIMARY KEY, version INTEGER NOT NULL)")
        execute(
            "CREATE TEMP TABLE IF NOT EXISTS $GENERATIONS(" +
                "table_name TEXT NOT NULL PRIMARY KEY, generation INTEGER NOT NULL)",
        )
        // Earlier builds kept their triggers in the database file, where Mihon's migrations would meet them
        triggers("main").keys.forEach { execute("DROP TRIGGER IF EXISTS main.$it") }
        // Triggers first, so nothing below meets one naming a table or column that isn't there
        val expected = expected(tables)
        val present = tables.filter { exists(it.name) }.mapTo(mutableSetOf()) { it.name }
        triggers("temp").forEach { (name, text) ->
            if (expected[name] != text || owner(name) !in present) execute("DROP TRIGGER IF EXISTS temp.$name")
        }
        legacy.filter { exists(it) }.forEach { execute("DROP TABLE $it") }
        legacy.forEach { name ->
            if (version(name) != null) execute("DELETE FROM $VERSIONS WHERE name = ?", name)
        }
        val skipped = mutableSetOf<NeiroTable>()
        val renewed = mutableSetOf<NeiroTable>()
        tables.forEach { table ->
            if (table.refs.any { it is Ref.Parent && it.table in skipped }) {
                logcat(LogPriority.ERROR) { "${table.name}: its parent was skipped, skipped" }
                skipped += table
            } else {
                // A renewed parent may have lost rows without its delete triggers (DROP TABLE fires none)
                val parentRenewed = table.refs.any { it is Ref.Parent && it.table in renewed }
                when (isolated(table)) {
                    Outcome.Skipped -> skipped += table
                    Outcome.Renewed -> renewed += table
                    Outcome.Kept -> if (parentRenewed) renewed += table
                }
            }
        }
        val kept = tables - skipped
        kept.forEach { table ->
            execute("INSERT OR IGNORE INTO temp.$GENERATIONS(table_name, generation) VALUES (?, 0)", table.name)
        }
        val existing = triggers("temp")
        expected(kept).forEach { (name, text) ->
            if (existing[name] != text) execute(text.replaceFirst("CREATE TRIGGER", "CREATE TEMP TRIGGER"))
        }
        // Each process makes the triggers before its first statement, so rows only lose their target unseen when
        // Mihon migrated, a setup failed or skipped a table, or a build before this one wrote (no marker then)
        val mihon = queryOne("PRAGMA user_version") { getLong(0)!! }!!
        val covered = version(VERSIONS)?.toLong() == mihon
        kept.filter { !covered || it in renewed }.forEach { table -> table.refs.forEach { execute(sweep(table, it)) } }
        verify(kept)
        if (skipped.isEmpty()) {
            if (!covered) setVersion(VERSIONS, mihon)
        } else if (version(VERSIONS) != null) {
            execute("DELETE FROM $VERSIONS WHERE name = ?", VERSIONS)
        }
    }

    /** [createOrRenew] inside a savepoint, rolled back when it skips or throws. */
    private suspend fun NeiroSql.isolated(table: NeiroTable): Outcome {
        execute("SAVEPOINT neiro_table")
        val outcome = try {
            createOrRenew(table)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "${table.name}: setup failed, skipped" }
            Outcome.Skipped
        }
        if (outcome == Outcome.Skipped) execute("ROLLBACK TO neiro_table")
        execute("RELEASE neiro_table")
        return outcome
    }

    /** Brings [table] to its declared version. */
    private suspend fun NeiroSql.createOrRenew(table: NeiroTable): Outcome {
        val existed = exists(table.name)
        val row = version(table.name)
        val stored = if (existed) row ?: 1 else null
        val renew = stored != null && stored != table.version
        if (renew) {
            // Its triggers name it: a rebuild's rename would fail on them
            expected(listOf(table)).keys.forEach { execute("DROP TRIGGER IF EXISTS temp.$it") }
            when (val onNew = table.onNewVersion) {
                NewVersion.Recreate -> execute("DROP TABLE IF EXISTS ${table.name}")
                is NewVersion.Migrate -> onNew.migrate(this, stored)
            }
        }
        execute(table.create)
        val own = columns(table.name)
        val missing = table.refs.flatMap { ref ->
            val (target, columns) = target(ref)
            val theirs = columns(target)
            ref.columns.filter { it.lowercase() !in own } +
                columns.filter { it.lowercase() !in theirs }.map { "$target.$it" }
        }
        if (missing.isNotEmpty()) {
            logcat(LogPriority.ERROR) { "${table.name}: ref columns $missing don't exist, skipped" }
            return Outcome.Skipped
        }
        table.indexes.forEach { execute(it) }
        if (row != table.version) setVersion(table.name, table.version.toLong())
        // New, renewed or first seen (made before the helper): its rows may point at nothing
        return if (!existed || renew || row == null) Outcome.Renewed else Outcome.Kept
    }

    private enum class Outcome { Kept, Renewed, Skipped }

    private suspend fun NeiroSql.version(name: String) =
        queryOne("SELECT version FROM $VERSIONS WHERE name = ?", name) { getLong(0)!!.toInt() }

    private suspend fun NeiroSql.setVersion(name: String, version: Long) =
        execute("INSERT OR REPLACE INTO $VERSIONS(name, version) VALUES (?, ?)", name, version)

    /** Compiles each statement that fires the triggers of [kept]; throws when one names something missing. */
    private suspend fun NeiroSql.verify(kept: List<NeiroTable>) {
        val parents = kept.flatMap { table -> table.refs.filterIsInstance<Ref.Parent>().map { it.table.name } }
        val statements = listOf(
            "DELETE FROM manga WHERE 0",
            "UPDATE manga SET source_id = source_id WHERE 0",
            "DELETE FROM chapter WHERE 0",
            "DELETE FROM category WHERE 0",
        ) + parents.distinct().map { "DELETE FROM $it WHERE 0" }
        statements.forEach { statement ->
            try {
                query("EXPLAIN $statement") { }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw IllegalStateException("Neiro triggers don't compile for: $statement", e)
            }
        }
    }

    private suspend fun NeiroSql.exists(table: String) =
        queryOne("SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ?", table) { } != null

    private suspend fun NeiroSql.columns(table: String) =
        query("SELECT name FROM pragma_table_info(?)", table) { getString(0)!!.lowercase() }.toSet()

    /** The `neiro_%` triggers in [schema] (`main` or `temp`), name to text. */
    private suspend fun NeiroSql.triggers(schema: String) = query(
        "SELECT name, sql FROM $schema.sqlite_master WHERE type = 'trigger' AND name LIKE 'neiro\\_%' ESCAPE '\\'",
    ) { getString(0)!! to getString(1) }.toMap()

    /** The declared table [trigger] belongs to, by its name. */
    private fun owner(trigger: String) = trigger.substringBefore("__ref", missingDelimiterValue = "")

    companion object {
        private const val VERSIONS = "neiro_schema"

        /** `TEMP`: per table, how often its triggers changed its rows on this connection. */
        internal const val GENERATIONS = "neiro_generation"
        private val CONFLICT_REPLACE = Regex("""\bON\s+CONFLICT\s+REPLACE\b""", RegexOption.IGNORE_CASE)
        private val REPLACE_WRITE = Regex(
            """\b(?:REPLACE\s+INTO|UPDATE\s+OR\s+REPLACE)\s+(?:(?:main|temp)\.)?["`]?(\w+)""",
            RegexOption.IGNORE_CASE,
        )
        private val IDENTIFIER = Regex("[A-Za-z_][A-Za-z0-9_]*")

        /** Neiro's own tables, [NeiroTables]. */
        val app by lazy { NeiroSchema(NeiroTables.all, NeiroTables.legacy) }

        /**
         * Set once [onOpen] has run [app]'s setup on the database this process opened; [NeiroDb.ready] skips its own
         * while it is true. Per process: a test opening several databases resets it before each.
         */
        @Volatile
        var opened = false

        /**
         * [app]'s setup, for Mihon's `onOpen`: runs on [driver], the callback's receiver, and never throws. A failure
         * is logged, the database stays as it was and [NeiroDb.ready] tries once more.
         */
        suspend fun onOpen(driver: SqlDriver) {
            try {
                app.setup(driver)
                opened = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                logcat(LogPriority.ERROR, e) { "Neiro tables setup failed" }
                uncovered(driver)
            }
        }

        /**
         * Records that [driver]'s writes run without the triggers after a failed setup, so the next setup that
         * succeeds deletes the rows they leave pointing at nothing. Never throws.
         */
        internal suspend fun uncovered(driver: SqlDriver) {
            try {
                DriverSql(driver).execute("DELETE FROM $VERSIONS WHERE name = ?", VERSIONS)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                logcat(LogPriority.WARN, e) { "Neiro tables: can't record the failed setup" }
            }
        }

        /**
         * Trigger name to its `CREATE TRIGGER` text as SQLite keeps it, for every ref of [tables]; setup runs it with
         * `TEMP`, which SQLite drops from the kept text.
         */
        private fun expected(tables: List<NeiroTable>): Map<String, String> = buildMap {
            tables.forEach { table ->
                table.refs.forEachIndexed { index, ref ->
                    val name = "${table.name}__ref$index"
                    val t = table.name
                    when (ref) {
                        is Ref.Manga -> put(name, onDelete(name, "manga", t, "${ref.column} = OLD.id"))
                        is Ref.Chapter -> put(name, onDelete(name, "chapter", t, "${ref.column} = OLD.id"))
                        is Ref.Category -> put(name, onDelete(name, "category", t, "${ref.column} = OLD.id"))
                        is Ref.Parent -> put(
                            name,
                            onDelete(name, ref.table.name, t, ref.columns.joinToString(" AND ") { "$it = OLD.$it" }),
                        )
                        is Ref.MangaKey -> {
                            val old = "${ref.source} = OLD.source_id AND ${ref.url} = OLD.remote_url"
                            put("${name}_delete", onDelete("${name}_delete", "manga", t, old))
                            put(
                                "${name}_move",
                                "CREATE TRIGGER ${name}_move AFTER UPDATE OF source_id, remote_url ON main.manga " +
                                    "WHEN OLD.source_id IS NOT NEW.source_id OR OLD.remote_url IS NOT NEW.remote_url " +
                                    "BEGIN ${count(t, old)}; UPDATE OR REPLACE $t SET ${ref.source} = NEW.source_id, " +
                                    "${ref.url} = NEW.remote_url WHERE $old; END",
                            )
                        }
                    }
                }
            }
        }

        /** The table [ref] points at, and its columns that [ref] matches. */
        private fun target(ref: Ref): Pair<String, List<String>> = when (ref) {
            is Ref.Manga -> "manga" to listOf("id")
            is Ref.Chapter -> "chapter" to listOf("id")
            is Ref.Category -> "category" to listOf("id")
            is Ref.MangaKey -> "manga" to listOf("source_id", "remote_url")
            is Ref.Parent -> ref.table.name to ref.columns
        }

        private fun onDelete(name: String, on: String, table: String, where: String) =
            "CREATE TRIGGER $name AFTER DELETE ON main.$on " +
                "BEGIN ${count(table, where)}; DELETE FROM $table WHERE $where; END"

        /** Counts a change of [table] when rows match [where]; a trigger body names the `TEMP` table unqualified. */
        private fun count(table: String, where: String) =
            "UPDATE $GENERATIONS SET generation = generation + 1 WHERE table_name = '$table' " +
                "AND EXISTS (SELECT 1 FROM $table WHERE $where)"

        /** Deletes the rows of [table] whose [ref] points at nothing. */
        private fun sweep(table: NeiroTable, ref: Ref): String {
            val t = table.name
            val (target, match) = when (ref) {
                is Ref.Manga -> "manga" to "manga.id = $t.${ref.column}"
                is Ref.Chapter -> "chapter" to "chapter.id = $t.${ref.column}"
                is Ref.Category -> "category" to "category.id = $t.${ref.column}"
                is Ref.MangaKey ->
                    "manga" to
                        "manga.source_id = $t.${ref.source} AND manga.remote_url = $t.${ref.url}"
                is Ref.Parent ->
                    ref.table.name to
                        ref.columns.joinToString(" AND ") { "${ref.table.name}.$it = $t.$it" }
            }
            val present = ref.columns.joinToString(" AND ") { "$t.$it IS NOT NULL" }
            return "DELETE FROM $t WHERE $present AND NOT EXISTS (SELECT 1 FROM $target WHERE $match)"
        }
    }
}
