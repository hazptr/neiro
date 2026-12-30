package neiro.downloads

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.Json

/**
 * A download folder by name: the series folder [series] in the source folder [source] under the downloads folder.
 * Names rather than uris, so a rename of either only has to update the open journals' index.
 */
@Serializable
data class FolderRef(val source: String, val series: String) {
    /** Whether this is the series folder [series] of Local source's folder instead ([local]). */
    val isLocal: Boolean get() = source == LOCAL_SOURCE

    companion object {
        /** The [source] standing for Local source's folder: no download source folder starts with a dot. */
        const val LOCAL_SOURCE = ".local"

        /** Local source's series folder [series]. */
        fun local(series: String) = FolderRef(LOCAL_SOURCE, series)
    }
}

/** A series by its source id and url, which a backup restore keeps (its database id it doesn't). */
@Serializable
data class SeriesRef(val sourceId: Long, val url: String)

/** The row a moved download becomes: its [url], its [origin] label and its [chapter] as it was on the old entry. */
@Serializable
data class MovedRow(val url: String, val origin: String? = null, val chapter: HiddenRow)

/** A migrated row ([row], its URL) whose download moved onto the listed chapter [chapter] (its URL): the row goes. */
@Serializable
data class MatchedRow(val row: String, val chapter: String)

/**
 * One download of a [MoveJournal]: [original] in the origin folder, [final] in the target one. Identity, to tell the
 * file from another under its names: [size] for a file; [files] and [bytes] (all levels) for a folder in the copy modes
 * and for [copied]; -1 where not known. [row]: the row it becomes once placed, null when it becomes a listed chapter's
 * download or is [copied]. [copied]: an earlier Copy put the same bytes under [final] already, so only the original
 * goes, by the copy route's last steps whatever the batch's mode: hidden, then deleted once compared with [final].
 * [match]: a migrated row's download going onto its listed chapter, the row leaving once it is placed.
 */
@Serializable
data class MoveEntry(
    val original: String,
    val final: String,
    val size: Long = -1,
    val files: Int = -1,
    val bytes: Long = -1,
    val row: MovedRow? = null,
    val copied: Boolean = false,
    val match: MatchedRow? = null,
) {
    internal val identity: Identity?
        get() = when {
            size >= 0 -> Identity(size)
            files >= 0 -> Identity(-1, files, bytes)
            else -> null
        }
}

/**
 * The record of a batch of moves from [origin] into [target], written and synced into the target folder before any of
 * its files is touched. [mode]: [MoveMode]'s name. [series]: the series the rows belong to.
 */
@Serializable
data class MoveJournal(
    val id: String,
    val mode: String,
    val origin: FolderRef,
    val target: FolderRef,
    val series: SeriesRef? = null,
    val entries: List<MoveEntry>,
) {
    internal val moveMode: MoveMode? get() = MoveMode.entries.firstOrNull { it.value == mode }

    fun encode(): String = journalJson.encodeToString(serializer(), this)

    companion object {
        fun decode(text: String): MoveJournal? = try {
            journalJson.decodeFromString(serializer(), text).takeIf { it.moveMode != null && it.id.isNotEmpty() }
        } catch (e: Exception) {
            null
        }
    }
}

/**
 * An open journal in the app's own index: its folders (updated when one is renamed), and the entries whose rows were
 * added or merged ([rowsAdded], written in the rows' transaction), so a settle run again never does either twice. [restored]:
 * indexed again from a journal found on disk (the index was lost), when rows are only added where neither a row nor its
 * record exists. [migration]: the library change still to make once the files are settled, cleared in the transaction
 * that makes it. [local]: the Local source entry still to make once a To Local batch's files are settled.
 */
@Serializable
data class OpenJournal(
    val id: String,
    val origin: FolderRef,
    val target: FolderRef,
    val rowsAdded: Set<Int> = emptySet(),
    val restored: Boolean = false,
    val migration: MigrationEnd? = null,
    val local: LocalEnd? = null,
) {
    fun encode(): String = journalJson.encodeToString(serializer(), this)

    companion object {
        fun decode(text: String): OpenJournal? = try {
            journalJson.decodeFromString(serializer(), text)
        } catch (e: Exception) {
            null
        }
    }
}

/**
 * The library change ending the migration a batch belongs to, as Mihon's migration makes it after the files: entry
 * [target] joins the library at [favoriteAt] with [current]'s chapter and viewer flags, [notes] (null: not migrated)
 * and, with [cover], its custom cover; with [replace] (Migrate, else Copy) [current] leaves the library unless some of
 * its downloads stay with it. It travels in the batch's index entry until made, so a recovery after the app stopped
 * mid-move finishes the migration the user started. [inPlace], [notPlanned], [planned]: the batch's downloads that were
 * there already, those that couldn't go, and those its journal moves. [run]: null in a recovery.
 */
@Serializable
data class MigrationEnd(
    val current: Long,
    val target: Long,
    val replace: Boolean,
    val favoriteAt: Long,
    val chapterFlags: Long = 0,
    val viewerFlags: Long = 0,
    val notes: String? = null,
    val cover: Boolean = false,
    val inPlace: Int = 0,
    val notPlanned: Int = 0,
    val planned: Int = 0,
    @Transient val run: MigrationRunning? = null,
)

/**
 * A migration in the run of the app that began it. What comes before its files, the marks, categories and links, waits
 * here ([add]) until something is sure to finish it: it is written with the journal, or without one with the library
 * change, all or nothing.
 */
class MigrationRunning {
    private val writes = ArrayList<suspend () -> Unit>()

    /** They are in the database, and the library change too or in a journal. */
    @Volatile var isWritten = false

    /** The library change is made. */
    @Volatile var isEnded = false

    /** What kept the library change from being made. */
    @Volatile var failure: Exception? = null

    /** [write] has to throw when it fails, as repositories do and Mihon's interactors don't. */
    fun add(write: suspend () -> Unit) {
        writes += write
    }

    /** Writes what waits, if it isn't there yet. Call inside the transaction, and set [isWritten] once that is over. */
    internal suspend fun write() {
        if (!isWritten) writes.forEach { it() }
    }
}

/**
 * What ends a To Local batch once its files are settled: Local source's entry for the folder [folder] is made (or the
 * one there is reused), refreshed from the folder and put in the library, and each placed file named in [states] hands
 * its Local chapter the state its download had. Every step can run again, so a recovery after the app stopped part way
 * makes it as the move would have.
 */
@Serializable
data class LocalEnd(val folder: String, val states: List<LocalChapterState> = emptyList())

/** The read state, bookmark and progress the download now named [file] had on its old chapter. */
@Serializable
data class LocalChapterState(val file: String, val read: Boolean, val bookmark: Boolean, val lastPageRead: Int)

/** How a batch's files go: by a rename inside the provider, by copy then delete, or by copy, keeping the original. */
enum class MoveMode(val value: String) {
    MOVE("move"),
    COPY("copy"),
    COPY_KEEP("copy-keep"),
}

/** A file's size, or a folder's [files] and [bytes] over all levels ([size] -1). */
internal data class Identity(val size: Long, val files: Int = -1, val bytes: Long = -1)

internal const val JOURNAL_PREFIX = ".neiro-journal-"
internal const val JOURNAL_PART_PREFIX = ".neiro-journalpart-"
internal const val IN_FLIGHT_PREFIX = ".neiro-in-"

private val journalJson = Json { ignoreUnknownKeys = true }

/** The hidden name entry [index] of journal [id] has while in flight; only that journal ever makes it. */
internal fun inFlightName(id: String, index: Int) = "$IN_FLIGHT_PREFIX$id-$index"

private val DEDUPE_TAIL = Regex(""" \(\d+\)$""")
private val DEDUPE_HEAD = Regex("""^ \(\d+\)""")

/**
 * Whether [name] is entry [index] of journal [id]'s in-flight name, as it is or as a provider deduped it: one ` (n)`
 * after it, or before it (Android's unique-name rule takes a name starting with a dot for an extension only). Exact:
 * `.neiro-in-J-1` is never `.neiro-in-J-12`.
 */
internal fun isInFlightName(name: String, id: String, index: Int): Boolean {
    val wanted = inFlightName(id, index)
    if (name == wanted) return true
    val trimmed = name.replaceFirst(DEDUPE_HEAD, "").replaceFirst(DEDUPE_TAIL, "")
    return trimmed == wanted && trimmed != name
}

/** Whether [name] is [base] as a provider deduped it: `base (n)`, or `stem (n).cbz` for an archive. */
internal fun isDedupedName(name: String, base: String): Boolean {
    val cbz = base.endsWith(".cbz", ignoreCase = true)
    val stem = if (cbz) base.dropLast(4) else base
    val rest = if (cbz) {
        if (!name.endsWith(".cbz", ignoreCase = true)) return false
        name.dropLast(4)
    } else {
        name
    }
    return rest.startsWith("$stem (") && DEDUPE_TAIL.matches(rest.substring(stem.length))
}

/** Names compare as shared storage does: case ignored, and a folder `X` and an archive `X.cbz` are one chapter. */
internal fun collisionKey(name: String): String = name.lowercase().removeSuffix(".cbz")
