package neiro.downloads

/**
 * An entry of a folder: a file of [size] bytes or a folder ([isDirectory], size -1), and whether the provider lets it
 * be renamed and deleted.
 */
internal class Node(
    val name: String,
    val isDirectory: Boolean,
    val size: Long,
    val canRename: Boolean = true,
    val canDelete: Boolean = true,
)

/** A folder's listing: [Listed] whole, the folder confirmed absent ([Missing]), or not known now ([Failed]). */
internal sealed interface Listing {
    class Listed(val nodes: List<Node>) : Listing

    data object Missing : Listing

    data object Failed : Listing
}

/** A folder found by its [FolderRef]: [At] its uri, confirmed absent ([Missing]), or not known now ([Failed]). */
internal sealed interface FolderAt {
    data class At(val uri: String) : FolderAt

    data object Missing : FolderAt

    data object Failed : FolderAt
}

/**
 * The storage under [DownloadMoves], folders named by their uri. No operation replaces an existing entry: each fails
 * instead. A false or an exception means the operation may or may not have happened; the journal decides from the
 * disk.
 */
internal interface MoveFs {
    /**
     * A view for one batch, used only while holding the folder locks of every folder it touches: it remembers each
     * folder's names from its first listing and keeps them current with its own changes, so a name check needn't list
     * the folder again.
     */
    fun batch(): MoveFs

    /** The folder [ref] names. */
    fun folder(ref: FolderRef): FolderAt

    fun list(folder: String): Listing

    /** The uri of the folder [name] in [folder]. */
    fun child(folder: String, name: String): String?

    /**
     * Whether [folder] holds [name] as the storage looks names up (where the storage ignores case, so does this),
     * asked directly; null when it can't be asked that way.
     */
    fun probe(folder: String, name: String): Boolean?

    /** [name]'s size, or a folder's files and bytes over all levels; null when that couldn't be read. */
    fun identity(folder: String, name: String): Identity?

    /** Whether [a] and [b] are one folder. */
    fun sameFolder(a: String, b: String): Boolean

    /** Whether a file moves from [from] to [to] by one rename of the provider. */
    fun movesByRename(from: String, to: String): Boolean

    /** Whether new files can be created in [folder]. */
    fun canCreate(folder: String): Boolean

    /** Renames [name] in [folder] to [newName]; false when it didn't end up exactly [newName] (undone then). */
    fun rename(folder: String, name: String, newName: String): Boolean

    /** Moves [name] from [from] into [to] under the same name. */
    fun moveInto(from: String, name: String, to: String): Boolean

    /** Copies [name] of [from] into [to] as [newName]: created name checked first, data synced, the copy checked. */
    fun copy(from: String, name: String, to: String, newName: String): Boolean

    /** Whether two files, or two folders all levels down, hold the same bytes. */
    fun sameContent(folderA: String, nameA: String, folderB: String, nameB: String): Boolean

    /** Deletes [name] in [folder], a folder with all it holds. */
    fun delete(folder: String, name: String): Boolean

    /** Writes a new file [name] in [folder] holding [text], synced to the disk; false when any of that failed. */
    fun writeSynced(folder: String, name: String, text: String): Boolean

    /** The text of [name] in [folder]; null when it couldn't be read. */
    fun read(folder: String, name: String): String?
}

/** The app's index of open journals, each write committed before it returns. */
internal interface OpenJournals {
    /** All open journals; null when the index couldn't be read. */
    suspend fun all(): List<OpenJournal>?

    /** Adds or replaces [entry] (by id); false when that couldn't be written. */
    suspend fun put(entry: OpenJournal): Boolean

    suspend fun remove(id: String): Boolean

    /**
     * Runs [block], then puts [entry], all or nothing: false, with nothing of either kept, when [block] returns false or
     * either fails.
     */
    suspend fun putAfter(entry: OpenJournal, block: suspend () -> Boolean): Boolean
}

/** Adds the rows of placed downloads to their series. */
internal fun interface RowSink {
    /**
     * Adds [rows] to [series], whose download folder [folder] the journal lies in. [restored]: only where neither a row
     * nor its record exists, and only when [folder] is the series' download folder. False to try again later.
     */
    suspend fun add(series: SeriesRef, folder: String, rows: List<MovedRow>, restored: Boolean): Boolean
}

/** A matched row's download, placed under its chapter's name [file]. */
data class MatchedFile(val match: MatchedRow, val file: String)

/** Merges matched rows whose downloads were placed onto their listed chapters. */
internal fun interface MatchSink {
    /**
     * Merges [matches] in [series], whose download folder [folder] the journal lies in: each row's state onto its
     * chapter, then the row goes. [restored]: only when [folder] is the series' download folder. False to try again
     * later.
     */
    suspend fun match(series: SeriesRef, folder: String, matches: List<MatchedFile>, restored: Boolean): Boolean
}

/** Says whose the files a move brings to a folder are, for the [DownloadIndex]. */
internal fun interface OwnerSink {
    /** In [folder] the files [named] are the chapters they give, null for nobody's, and those [gone] aren't there. */
    suspend fun write(folder: FolderRef, named: Map<String, ChapterAddress?>, gone: List<String>)
}

/** Makes the library change that ends a migration ([MigrationEnd]). */
internal fun interface MigrationSink {
    /**
     * Makes [end]'s library change, [placed] of its downloads with the new entry and [failed] not; [recovered]: by a
     * recovery after the app stopped, which says what it finished. False to try again later. Mostly inside a database
     * transaction: nothing in it may wait for what needs the database.
     */
    suspend fun end(end: MigrationEnd, placed: Int, failed: Int, recovered: Boolean): Boolean
}

/** Makes the Local source entry ending a To Local batch ([LocalEnd]). */
internal fun interface LocalSink {
    /**
     * Makes [end]'s entry, the files [placed] (final names) now in its folder; [recovered]: by a recovery after the app
     * stopped. False to try again later.
     */
    suspend fun end(end: LocalEnd, placed: List<String>, recovered: Boolean): Boolean
}
