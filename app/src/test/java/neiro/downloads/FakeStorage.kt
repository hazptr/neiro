package neiro.downloads

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream

/** Stands for the process dying: never caught by the code under test, which only catches [Exception]. */
class Crash : Error("crash")

/**
 * In-memory [RawStorage] with Android providers' quirks and crash injection. Folders are paths (`/source/series`) under
 * the downloads root; a [FolderRef] names `/source/series`. Every call that changes something counts as one op;
 * [crashAt] makes the op of that number (from 0) throw [Crash] before it does anything. A folder delete deletes its
 * entries one op each, so a crash can cut it short. Data written is lost by a [powerCut] unless synced.
 */
internal class FakeStorage : RawStorage {

    sealed class Entry {
        class File(var data: ByteArray, var durable: ByteArray?) : Entry()

        class Dir(val children: LinkedHashMap<String, Entry> = LinkedHashMap()) : Entry()
    }

    val root = Entry.Dir()

    var ops = 0
    var crashAt = Int.MAX_VALUE

    /** It dies once a rename, move or delete is done, not before it. */
    var diesAfter = false

    /** A rename or move onto a taken name lands as `name (1)` (Android's unique name), else it fails. */
    var dedupe = true

    /** A rename onto a taken name replaces it (file://). */
    var replaceOnRename = false

    /** Names whose next rename or create lands as the deduped name though free, once each. */
    val landAsVariant = HashSet<String>()

    /** Op numbers that do their work and then report failure. */
    val worksButFails = HashSet<Int>()

    /** Names a listing leaves out, once each. */
    val shortList = HashSet<String>()

    /** Folders whose next listings fail, with how many. */
    val failList = HashMap<String, Int>()

    /** The provider can't be asked for one name: no probe, no stat. */
    var probeNull = false

    /** A probe that matches case exactly, where renames still clash ignoring case. */
    var probeExactCase = false

    /** How many times each folder was listed. */
    val lists = HashMap<String, Int>()

    /** How many folders were listed, for Mihon's parts too. To find a folder by its name lists the two above it. */
    var listings = 0

    /** A sync throws for names this matches. */
    var syncFails: (String) -> Boolean = { false }

    /** A sync of names this matches claims success without making the data durable. */
    var syncLies: (String) -> Boolean = { false }

    /** Deletes of names this matches fail. */
    var deleteFails: (String) -> Boolean = { false }

    /** Folder paths under these prefixes are another volume: moves between volumes aren't renames. */
    val otherVolumes = HashSet<String>()

    var createAllowed = true

    /** The card was pulled: nothing is found, listed or done. */
    @Volatile
    var isAway = false

    /** Every entry deleted, as folder and name. */
    val deleted = ArrayList<Pair<String, String>>()

    /**
     * Called before a rename, move or create (op, folder, name, new name), outside the lock: a test holds entries at
     * chosen steps here. Every call is synchronized otherwise, as entries run side by side.
     */
    @Volatile
    var beforeOp: (op: String, folder: String, name: String, newName: String?) -> Unit = { _, _, _, _ -> }

    private fun tick(): Int {
        val op = ops++
        if (op > crashAt || (op == crashAt && !diesAfter)) throw Crash()
        return op
    }

    private fun <T> T.orDied(): T = also { if (ops > crashAt) throw Crash() }

    @Synchronized
    fun dir(path: String): Entry.Dir? {
        if (isAway) return null
        var at: Entry = root
        path.split('/').filter { it.isNotEmpty() }.forEach { part ->
            at = (at as? Entry.Dir)?.children?.get(part) ?: return null
        }
        return at as? Entry.Dir
    }

    @Synchronized
    fun mkdirs(path: String): Entry.Dir {
        var at = root
        path.split('/').filter { it.isNotEmpty() }.forEach { part ->
            at = at.children.getOrPut(part) { Entry.Dir() } as Entry.Dir
        }
        return at
    }

    @Synchronized
    fun putFile(path: String, name: String, data: ByteArray) {
        mkdirs(path).children[name] = Entry.File(data, data)
    }

    @Synchronized
    fun putFolder(path: String, name: String, files: Map<String, ByteArray>) {
        val dir = mkdirs("$path/$name")
        files.forEach { (n, d) -> dir.children[n] = Entry.File(d, d) }
    }

    /** Unsynced data is lost: files go back to what was last synced, files never synced are empty. */
    fun powerCut() {
        fun walk(dir: Entry.Dir) {
            dir.children.values.forEach {
                when (it) {
                    is Entry.File -> it.data = it.durable ?: ByteArray(0)
                    is Entry.Dir -> walk(it)
                }
            }
        }
        walk(root)
    }

    /** Everything under [path], as name to content (folders flattened with `/`), for comparisons. */
    @Synchronized
    fun snapshot(path: String = ""): Map<String, String> {
        val out = sortedMapOf<String, String>()
        fun walk(prefix: String, dir: Entry.Dir) {
            dir.children.forEach { (name, entry) ->
                when (entry) {
                    is Entry.File -> out["$prefix/$name"] = entry.data.decodeToString()

                    is Entry.Dir -> {
                        out["$prefix/$name/"] = ""
                        walk("$prefix/$name", entry)
                    }
                }
            }
        }
        dir(path)?.let { walk(path, it) }
        return out
    }

    @Synchronized
    fun names(path: String): List<String> = dir(path)?.children?.keys?.toList().orEmpty()

    private fun taken(dir: Entry.Dir, name: String) = dir.children.keys.any { it.equals(name, ignoreCase = true) }

    /** Android's unique name: ` (n)` before an archive's extension, or before the whole of a dot-leading name. */
    private fun unique(dir: Entry.Dir, name: String): String {
        var n = 1
        while (true) {
            val candidate = when {
                name.startsWith('.') -> " ($n)$name"
                name.endsWith(".cbz") -> "${name.dropLast(4)} ($n).cbz"
                else -> "$name ($n)"
            }
            if (!taken(dir, candidate)) return candidate
            n++
        }
    }

    private fun landing(dir: Entry.Dir, name: String, self: String? = null): String? {
        if (landAsVariant.remove(name)) return unique(dir, name)
        val clash = dir.children.keys.firstOrNull { it.equals(name, ignoreCase = true) && it != self }
        return when {
            clash == null -> name

            replaceOnRename -> {
                dir.children.remove(clash)
                name
            }

            dedupe -> unique(dir, name)

            else -> null
        }
    }

    @Synchronized
    override fun folder(ref: FolderRef): FolderAt {
        val path = "/${ref.source}/${ref.series}"
        listings += 2
        if (isAway || failList.containsKey(path)) return FolderAt.Failed
        return if (dir(path) != null) FolderAt.At(path) else FolderAt.Missing
    }

    @Synchronized
    override fun list(folder: String): Listing {
        listings++
        failList[folder]?.let { left ->
            if (left > 0) {
                failList[folder] = left - 1
                return Listing.Failed
            }
            failList.remove(folder)
        }
        if (isAway) return Listing.Failed
        lists.merge(folder, 1, Int::plus)
        val dir = dir(folder) ?: return Listing.Missing
        val nodes = dir.children.mapNotNull { (name, entry) ->
            if (shortList.remove(name)) return@mapNotNull null
            when (entry) {
                is Entry.File -> Node(name, false, entry.data.size.toLong())
                is Entry.Dir -> Node(name, true, -1)
            }
        }
        return Listing.Listed(nodes)
    }

    @Synchronized
    override fun child(folder: String, name: String): String? =
        if (dir(folder)?.children?.get(name) is Entry.Dir) "$folder/$name" else null

    @Synchronized
    override fun probe(folder: String, name: String): Boolean? {
        if (probeNull) return null
        val dir = dir(folder) ?: return false
        return if (probeExactCase) name in dir.children else taken(dir, name)
    }

    @Synchronized
    override fun stat(folder: String, name: String): Node? {
        if (probeNull) return null
        return when (val entry = dir(folder)?.children?.get(name)) {
            is Entry.File -> Node(name, false, entry.data.size.toLong())
            is Entry.Dir -> Node(name, true, -1)
            null -> null
        }
    }

    override fun sameFolder(a: String, b: String) = a == b

    private fun volume(path: String) = otherVolumes.firstOrNull { path.startsWith(it) }

    override fun movesByRename(from: String, to: String) = volume(from) == volume(to)

    override fun canCreate(folder: String) = createAllowed

    /** Renames asked for, done or not. */
    var renames = 0

    override fun rename(folder: String, name: String, newName: String): String? {
        beforeOp("rename", folder, name, newName)
        return synchronized(this) { renameNow(folder, name, newName).orDied() }
    }

    private fun renameNow(folder: String, name: String, newName: String): String? {
        renames++
        val op = tick()
        val dir = dir(folder) ?: return null
        val entry = dir.children[name] ?: return null
        val landed = landing(dir, newName, self = name) ?: return null
        dir.children.remove(name)
        dir.children[landed] = entry
        return if (op in worksButFails) null else landed
    }

    override fun moveInto(from: String, name: String, to: String): String? {
        beforeOp("moveInto", from, name, null)
        return synchronized(this) { moveNow(from, name, to).orDied() }
    }

    private fun moveNow(from: String, name: String, to: String): String? {
        val op = tick()
        val source = dir(from) ?: return null
        val target = dir(to) ?: return null
        val entry = source.children[name] ?: return null
        val landed = landing(target, name) ?: return null
        source.children.remove(name)
        target.children[landed] = entry
        return if (op in worksButFails) null else landed
    }

    override fun createDirectory(folder: String, name: String): String? {
        beforeOp("createDirectory", folder, name, null)
        return synchronized(this) { createDirectoryNow(folder, name) }
    }

    private fun createDirectoryNow(folder: String, name: String): String? {
        tick()
        val dir = dir(folder) ?: return null
        val landed = landing(dir, name) ?: return null
        dir.children[landed] = Entry.Dir()
        return landed
    }

    override fun createFile(folder: String, name: String): String? {
        beforeOp("createFile", folder, name, null)
        return synchronized(this) { createFileNow(folder, name) }
    }

    private fun createFileNow(folder: String, name: String): String? {
        tick()
        val dir = dir(folder) ?: return null
        val landed = landing(dir, name) ?: return null
        dir.children[landed] = Entry.File(ByteArray(0), null)
        return landed
    }

    @Synchronized
    override fun writeSynced(folder: String, name: String, data: InputStream) {
        tick()
        val file = dir(folder)?.children?.get(name) as? Entry.File ?: throw IOException("no $name")
        file.data = data.readBytes()
        if (syncFails(name)) throw IOException("sync failed")
        if (!syncLies(name)) file.durable = file.data.copyOf()
    }

    @Synchronized
    override fun open(folder: String, name: String): InputStream? {
        val file = dir(folder)?.children?.get(name) as? Entry.File ?: return null
        return ByteArrayInputStream(file.data)
    }

    @Synchronized
    override fun delete(folder: String, name: String): Boolean {
        val dir = dir(folder) ?: return false
        val entry = dir.children[name] ?: return false
        if (deleteFails(name)) {
            tick()
            return false
        }
        if (entry is Entry.Dir) {
            entry.children.keys.toList().forEach { child -> if (!delete("$folder/$name", child)) return false }
        }
        tick()
        dir.children.remove(name)
        deleted += folder to name
        return true.orDied()
    }
}

/** [OpenJournals] in memory, kept across a simulated restart. */
internal class FakeJournals : OpenJournals {
    val entries = LinkedHashMap<String, OpenJournal>()
    var failPut = false
    var failRemove = false

    /** What the entry of a migration that has ended can't be written for. */
    var failEnd: Exception? = null

    override suspend fun all(): List<OpenJournal> = entries.values.toList()

    override suspend fun put(entry: OpenJournal): Boolean {
        if (failPut) return false
        entries[entry.id] = entry
        return true
    }

    override suspend fun remove(id: String): Boolean {
        if (failRemove) return false
        entries.remove(id)
        return true
    }

    // Not transactional: the rows' fake keeps what the block added
    override suspend fun putAfter(entry: OpenJournal, block: suspend () -> Boolean): Boolean {
        if (failPut || !block()) return false
        if (entry.migration == null) failEnd?.let { throw it }
        return put(entry)
    }
}

/** [RowSink] that records the rows added, by url, with how many times. */
internal class FakeRows : RowSink {
    val added = LinkedHashMap<String, Int>()
    var fail = false
    var lastRestored: Boolean? = null

    override suspend fun add(series: SeriesRef, folder: String, rows: List<MovedRow>, restored: Boolean): Boolean {
        if (fail) return false
        lastRestored = restored
        rows.forEach { added[it.url] = (added[it.url] ?: 0) + 1 }
        return true
    }
}

/** [MigrationSink] that records each library change made: the end, placed, failed, and whether a recovery made it. */
internal class FakeEnds : MigrationSink {
    val made = mutableListOf<Triple<Int, Int, Boolean>>()

    override suspend fun end(end: MigrationEnd, placed: Int, failed: Int, recovered: Boolean): Boolean {
        made += Triple(placed, failed, recovered)
        return true
    }
}

/** [MatchSink] that counts how often each row was merged; [onMatch] sees each call. */
internal class FakeMerges : MatchSink {
    val merged = LinkedHashMap<String, Int>()
    var fail = false
    var onMatch: (List<MatchedFile>) -> Unit = {}

    override suspend fun match(
        series: SeriesRef,
        folder: String,
        matches: List<MatchedFile>,
        restored: Boolean,
    ): Boolean {
        if (fail) return false
        onMatch(matches)
        matches.forEach { merged[it.match.row] = (merged[it.match.row] ?: 0) + 1 }
        return true
    }
}
