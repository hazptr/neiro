package neiro.data.db

/**
 * A Neiro table in Mihon's database, created and kept by [NeiroSchema].
 *
 * @property name the table's name, starting with `neiro_`.
 * @property version raised whenever [create] or [indexes] change; a different stored version runs [onNewVersion].
 * @property create `CREATE TABLE IF NOT EXISTS <name>(...)`, without foreign keys.
 * @property indexes `CREATE [UNIQUE] INDEX IF NOT EXISTS <name>... ON <name>(...)` statements: on this table, each
 *   index name starting with the table's name.
 * @property refs the columns pointing at rows elsewhere; a row goes when the row it points at does. The primary key
 *   or an index (without `WHERE`) starts with each ref's columns, in any order.
 */
class NeiroTable(
    val name: String,
    val version: Int,
    val create: String,
    val indexes: List<String> = emptyList(),
    val refs: List<Ref> = emptyList(),
    val onNewVersion: NewVersion = NewVersion.Recreate,
) {
    init {
        require(name.startsWith("neiro_") && IDENTIFIER.matches(name)) { "Neiro table name: $name" }
        require(version >= 1) { "$name: version starts at 1" }
        val body = Regex("""\s*CREATE\s+TABLE\s+IF\s+NOT\s+EXISTS\s+$name\s*\((.*)\)[^)]*""", DOT_ALL)
            .matchEntire(create)
            ?.groupValues?.get(1)
        requireNotNull(body) { "$name: create is not CREATE TABLE IF NOT EXISTS $name(...)" }
        require(!REFERENCES.containsMatchIn(create)) { "$name: no foreign keys" }
        val keys = buildList {
            primaryKey(body)?.let(::add)
            indexes.forEach { index ->
                val match = requireNotNull(INDEX.matchEntire(index)) {
                    "$name: index is not CREATE INDEX IF NOT EXISTS <name> ON <table>(...): $index"
                }
                val (indexName, table, columns, where) = match.destructured
                require(table.equals(name, ignoreCase = true) && indexName.startsWith(name, ignoreCase = true)) {
                    "$name: index $indexName is on $table or not named after $name"
                }
                if (where.isBlank()) add(columnNames(columns))
            }
        }
        refs.forEach { ref ->
            require(ref.columns.isNotEmpty() && ref.columns.all(IDENTIFIER::matches)) { "$name: ref columns $ref" }
            val wanted = ref.columns.map { it.lowercase() }.toSet()
            require(keys.any { it.size >= wanted.size && it.take(wanted.size).toSet() == wanted }) {
                "$name: no primary key or index starts with ${ref.columns}"
            }
        }
    }

    override fun toString() = "NeiroTable($name, v$version)"

    private companion object {
        val DOT_ALL = setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        val IDENTIFIER = Regex("[A-Za-z_][A-Za-z0-9_]*")
        val INDEX = Regex(
            """\s*CREATE\s+(?:UNIQUE\s+)?INDEX\s+IF\s+NOT\s+EXISTS\s+(\w+)\s+ON\s+(\w+)\s*\(([^)]*)\)\s*(WHERE\s.*)?""",
            DOT_ALL,
        )
        val REFERENCES = Regex("""\bREFERENCES\b""", RegexOption.IGNORE_CASE)
        val PRIMARY_KEY = Regex("""\bPRIMARY\s+KEY\b""", RegexOption.IGNORE_CASE)
        val KEY_CONSTRAINT = Regex("""(?:CONSTRAINT\s+\w+\s+)?PRIMARY\s+KEY\s*\(([^)]*)\).*""", DOT_ALL)
        val CONSTRAINT = Regex("""(CONSTRAINT|PRIMARY|UNIQUE|CHECK|FOREIGN)\b.*""", DOT_ALL)

        /** The primary key's columns, lowercased: a `PRIMARY KEY(...)` constraint or a column's own. */
        fun primaryKey(body: String): List<String>? = topLevel(body).firstNotNullOfOrNull { part ->
            KEY_CONSTRAINT.matchEntire(part)?.let { columnNames(it.groupValues[1]) }
                ?: part.takeIf { !CONSTRAINT.matches(it) && PRIMARY_KEY.containsMatchIn(it) }
                    ?.let { listOf(it.substringBefore(' ').lowercase()) }
        }

        /** The column names of an index or key column list (`a, b COLLATE NOCASE, c DESC`), lowercased. */
        fun columnNames(list: String) = list.split(',').map { it.trim().substringBefore(' ').lowercase() }

        /** [body] split at its top-level commas, each part trimmed. */
        fun topLevel(body: String): List<String> {
            val parts = mutableListOf<String>()
            var depth = 0
            var start = 0
            body.forEachIndexed { i, c ->
                when (c) {
                    '(' -> depth++

                    ')' -> depth--

                    ',' -> if (depth == 0) {
                        parts += body.substring(start, i).trim()
                        start = i + 1
                    }
                }
            }
            parts += body.substring(start).trim()
            return parts
        }
    }
}

/** Columns of a [NeiroTable] that point at a row elsewhere. A row whose target is gone is deleted. */
sealed interface Ref {
    /** This table's columns that hold the target's key. */
    val columns: List<String>

    /** [column] holds a `manga.id`. */
    data class Manga(val column: String) : Ref {
        override val columns get() = listOf(column)
    }

    /** [column] holds a `chapter.id`. */
    data class Chapter(val column: String) : Ref {
        override val columns get() = listOf(column)
    }

    /** [column] holds a `category.id`. */
    data class Category(val column: String) : Ref {
        override val columns get() = listOf(column)
    }

    /**
     * [source] and [url] hold a series' `manga.source_id` and `manga.remote_url`. When those change on the series, the
     * row's columns change with them; a row already holding the new key is replaced.
     */
    data class MangaKey(val source: String, val url: String) : Ref {
        override val columns get() = listOf(source, url)
    }

    /**
     * [columns] hold a row of [table] under the same column names. [table] comes before this one in the list and has
     * no [MangaKey] ref: a move replacing one of its rows wouldn't delete the children.
     */
    data class Parent(val table: NeiroTable, override val columns: List<String>) : Ref
}

/** What [NeiroSchema] does with a table whose stored version differs from [NeiroTable.version]. */
sealed interface NewVersion {
    /** Drops the table with its rows and creates it again. */
    data object Recreate : NewVersion

    /**
     * Runs [migrate] with the stored version, which may also be higher than the declared one (written by a later
     * build), before the indexes are created; the stored version then becomes the declared one. A table that exists
     * without a stored version is at version 1. The table's triggers are dropped before [migrate] runs and made again
     * after it, so it may rebuild the table (create a new one, copy, drop, rename), without foreign keys like [create].
     * A throw leaves the table, its rows and triggers as they were and skips it, with its [Ref.Parent] children, until
     * the next setup.
     *
     * [migrate] runs inside the setup, while the driver holds the database's open: it must use only the [NeiroSql] it
     * is given. A call to [NeiroDb] or to the app's driver from it may never return.
     */
    class Migrate(val migrate: suspend NeiroSql.(from: Int) -> Unit) : NewVersion
}
