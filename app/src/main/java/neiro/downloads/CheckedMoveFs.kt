package neiro.downloads

import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import java.io.InputStream

/**
 * The storage as the provider offers it, which [CheckedMoveFs] makes safe: a call may land under another name than the
 * one asked for (a provider dedupes a taken name, or adds an extension), and file:// renames replace.
 */
internal interface RawStorage {
    fun folder(ref: FolderRef): FolderAt

    fun list(folder: String): Listing

    /** The uri of the folder [name] in [folder], when it is one. */
    fun child(folder: String, name: String): String?

    /** Whether [name] is in [folder] as the storage looks names up (ignoring case where it does); null: can't ask. */
    fun probe(folder: String, name: String): Boolean?

    /** The entry [name] of [folder] read directly by its name; null when it isn't there or can't be read that way. */
    fun stat(folder: String, name: String): Node?

    fun sameFolder(a: String, b: String): Boolean

    fun movesByRename(from: String, to: String): Boolean

    fun canCreate(folder: String): Boolean

    /** Renames [name] to [newName]; the name it has afterwards, null when it wasn't renamed. */
    fun rename(folder: String, name: String, newName: String): String?

    /** Moves [name] from [from] into [to]; its name there, null when it didn't move. */
    fun moveInto(from: String, name: String, to: String): String?

    /** Creates an empty folder; the name it got, null when none was made. */
    fun createDirectory(folder: String, name: String): String?

    /** Creates an empty file; the name it got, null when none was made. */
    fun createFile(folder: String, name: String): String?

    /** Writes [data] into the existing file [name] and syncs it to the disk; throws when either fails. */
    fun writeSynced(folder: String, name: String, data: InputStream)

    fun open(folder: String, name: String): InputStream?

    fun delete(folder: String, name: String): Boolean
}

/**
 * [MoveFs] over [RawStorage]: never replaces (the name is checked right before; the folder locks keep other writers
 * out), every resulting name verified and a wrong one undone, copies synced and checked whole.
 *
 * [known]: a [batch]'s memory of its folders' names, null outside a batch (every check lists the folder again).
 */
internal class CheckedMoveFs private constructor(
    private val raw: RawStorage,
    private val known: KnownNames?,
) : MoveFs {

    constructor(raw: RawStorage) : this(raw, null)

    override fun batch(): MoveFs = CheckedMoveFs(raw, KnownNames(raw))

    override fun folder(ref: FolderRef) = raw.folder(ref)

    override fun list(folder: String): Listing {
        if (known == null) return raw.list(folder)
        val since = known.listing()
        var listing: Listing = Listing.Failed
        try {
            listing = raw.list(folder)
        } finally {
            known.listed(folder, listing, since)
        }
        return listing
    }

    override fun child(folder: String, name: String) = raw.child(folder, name)

    override fun probe(folder: String, name: String) = raw.probe(folder, name)

    override fun sameFolder(a: String, b: String) = raw.sameFolder(a, b)

    override fun movesByRename(from: String, to: String) = raw.movesByRename(from, to)

    override fun canCreate(folder: String) = raw.canCreate(folder)

    /**
     * Whether [folder] has [name] ignoring case; null when that couldn't be told. The storage is asked for the name
     * first: a yes is final. Where it can't be asked, the folder is listed. Where it says no, a batch's [known] names
     * answer for the case-insensitive part (listed once, then kept current by this batch's own changes); a name they
     * hold is listed again before it counts, as something outside the app may have removed it.
     */
    private fun taken(folder: String, name: String): Boolean? {
        val probed = raw.probe(folder, name)
        if (probed == true) return true
        if (probed == null || known == null) return listedTaken(folder, name)
        return when (known.has(folder, name)) {
            false -> false
            true, null -> listedTaken(folder, name)
        }
    }

    private fun listedTaken(folder: String, name: String): Boolean? {
        val listed = list(folder) as? Listing.Listed ?: return null
        return listed.nodes.any { it.name.equals(name, ignoreCase = true) }
    }

    /** [name] in [folder], read directly or else found in a listing; null when it isn't there or can't be read. */
    private fun node(folder: String, name: String): Node? = raw.stat(folder, name)
        ?: (list(folder) as? Listing.Listed)?.nodes?.firstOrNull { it.name == name }

    override fun rename(folder: String, name: String, newName: String): Boolean {
        if (name == newName) return true
        // A change of case only is the file itself
        if (!name.equals(newName, ignoreCase = true) && taken(folder, newName) != false) return false
        val got = try {
            raw.rename(folder, name, newName)
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Renaming $name to $newName failed" }
            null
        } ?: return happened(folder, name, folder, newName)
        if (got == newName) {
            known?.renamed(folder, name, folder, newName)
            return true
        }
        logcat(LogPriority.WARN) { "Renaming $name to $newName gave $got; undoing" }
        known?.forget(folder)
        raw.rename(folder, got, name)
        return false
    }

    /**
     * After a call that reported failure: whether it happened anyway, [name] gone from [from] and [newName] in [to],
     * by one listing of each.
     */
    private fun happened(from: String, name: String, to: String, newName: String): Boolean {
        val arrived = (list(to) as? Listing.Listed)?.nodes?.any { it.name == newName } ?: return false
        if (!arrived) return false
        val left = (list(from) as? Listing.Listed)?.nodes?.none { it.name == name } ?: return false
        return left
    }

    override fun moveInto(from: String, name: String, to: String): Boolean {
        if (taken(to, name) != false) return false
        val got = try {
            raw.moveInto(from, name, to)
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Moving $name failed" }
            null
        } ?: return happened(from, name, to, name)
        if (got == name) {
            known?.renamed(from, name, to, name)
            return true
        }
        logcat(LogPriority.WARN) { "Moving $name gave $got; renaming it back" }
        known?.forget(from)
        known?.forget(to)
        return raw.rename(to, got, name) == name
    }

    override fun copy(from: String, name: String, to: String, newName: String): Boolean {
        if (taken(to, newName) != false) return false
        val source = node(from, name) ?: return false
        val expected = identity(from, source) ?: return false
        val copied = try {
            copyNode(from, source, to, newName)
        } catch (e: Exception) {
            known?.forget(to)
            throw e
        }
        if (!copied) {
            known?.forget(to)
            return false
        }
        known?.added(to, newName)
        return identity(to, newName) == expected
    }

    /** Copies [node] of [from] into [to] as [newName]; every created name checked before data goes in. */
    private fun copyNode(from: String, node: Node, to: String, newName: String): Boolean {
        if (!node.isDirectory) {
            if (!created(to, newName, raw.createFile(to, newName))) return false
            val input = raw.open(from, node.name) ?: return false
            input.use { raw.writeSynced(to, newName, it) }
            return true
        }
        if (!created(to, newName, raw.createDirectory(to, newName))) return false
        val source = raw.child(from, node.name) ?: return false
        val copy = raw.child(to, newName) ?: return false
        val children = (raw.list(source) as? Listing.Listed)?.nodes ?: return false
        return children.all { copyNode(source, it, copy, it.name) }
    }

    /** Whether a create asked for [wanted] made exactly that; anything else it made is deleted (it is empty). */
    private fun created(folder: String, wanted: String, got: String?): Boolean {
        if (got == wanted) return true
        if (got != null) {
            logcat(LogPriority.WARN) { "Creating $wanted gave $got; removed" }
            raw.delete(folder, got)
        }
        return false
    }

    override fun identity(folder: String, name: String): Identity? = node(folder, name)?.let { identity(folder, it) }

    /** [identity] of [node], as listed in [folder]. */
    private fun identity(folder: String, node: Node): Identity? {
        if (!node.isDirectory) return node.size.takeIf { it >= 0 }?.let { Identity(it) }
        val tally = tally(raw.child(folder, node.name) ?: return null) ?: return null
        return Identity(-1, tally.first, tally.second)
    }

    private fun tally(folder: String): Pair<Int, Long>? {
        val nodes = (raw.list(folder) as? Listing.Listed)?.nodes ?: return null
        var files = 0
        var bytes = 0L
        nodes.forEach { node ->
            if (node.isDirectory) {
                val inner = tally(raw.child(folder, node.name) ?: return null) ?: return null
                files += inner.first
                bytes += inner.second
            } else {
                if (node.size < 0) return null
                files++
                bytes += node.size
            }
        }
        return files to bytes
    }

    override fun sameContent(folderA: String, nameA: String, folderB: String, nameB: String): Boolean {
        val a = node(folderA, nameA) ?: return false
        val b = node(folderB, nameB) ?: return false
        if (a.isDirectory != b.isDirectory) return false
        if (!a.isDirectory) return sameBytes(folderA, nameA, folderB, nameB)
        val childA = raw.child(folderA, nameA) ?: return false
        val childB = raw.child(folderB, nameB) ?: return false
        val listA = (raw.list(childA) as? Listing.Listed)?.nodes ?: return false
        val listB = (raw.list(childB) as? Listing.Listed)?.nodes ?: return false
        if (listA.map { it.name }.toSet() != listB.map { it.name }.toSet() || listA.size != listB.size) return false
        return listA.all { sameContent(childA, it.name, childB, it.name) }
    }

    private fun sameBytes(folderA: String, nameA: String, folderB: String, nameB: String): Boolean {
        val a = raw.open(folderA, nameA) ?: return false
        val b = raw.open(folderB, nameB) ?: return false.also { a.close() }
        a.use { inA ->
            b.use { inB ->
                val bufA = ByteArray(BUFFER)
                val bufB = ByteArray(BUFFER)
                while (true) {
                    val n = inA.readFully(bufA)
                    val m = inB.readFully(bufB)
                    if (n != m) return false
                    if (n == 0) return true
                    if (!bufA.copyOf(n).contentEquals(bufB.copyOf(m))) return false
                }
            }
        }
    }

    override fun delete(folder: String, name: String): Boolean {
        val deleted = try {
            raw.delete(folder, name)
        } catch (e: Exception) {
            known?.forget(folder)
            throw e
        }
        // A folder's delete that failed part way may have taken some of it, or none
        if (deleted) known?.removed(folder, name) else known?.forget(folder)
        return deleted
    }

    override fun writeSynced(folder: String, name: String, text: String): Boolean {
        if (taken(folder, name) != false) return false
        if (!created(folder, name, raw.createFile(folder, name))) {
            known?.forget(folder)
            return false
        }
        known?.added(folder, name)
        return try {
            raw.writeSynced(folder, name, text.byteInputStream())
            true
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Couldn't write $name" }
            false
        }
    }

    override fun read(folder: String, name: String): String? = try {
        raw.open(folder, name)?.use { it.readBytes().decodeToString() }
    } catch (e: Exception) {
        logcat(LogPriority.WARN, e) { "Couldn't read $name" }
        null
    }

    private companion object {
        const val BUFFER = 64 * 1024

        /** Reads until [buffer] is full or the stream ends; how many bytes it read. */
        fun InputStream.readFully(buffer: ByteArray): Int {
            var total = 0
            while (total < buffer.size) {
                val n = read(buffer, total, buffer.size - total)
                if (n < 0) break
                total += n
            }
            return total
        }
    }
}

/**
 * A batch's names of each folder it listed, as listed and then changed by the batch itself, compared ignoring case.
 * Only sound while the batch holds the folder locks of those folders: then nothing in the app changes them but the
 * batch. A folder named by two uris is one folder ([RawStorage.sameFolder]). Safe to use from several threads (a
 * batch's entries run side by side): a listing taken while the batch's other entries changed the folder keeps the
 * names they added during it, which it may have missed (a name they removed may stay: a held name is listed again
 * before it counts).
 */
internal class KnownNames(private val raw: RawStorage) {
    /** Per folder (its first uri seen), each case-folded name with how many entries have it. */
    private val folders = LinkedHashMap<String, HashMap<String, Int>>()

    /** Listings under way. */
    private var listings = 0

    /** While a listing is under way, each name added (folder uri, case-folded name), in order. */
    private val addedSince = ArrayList<Pair<String, String>>()

    private fun key(folder: String): String =
        folders.keys.firstOrNull { it == folder } ?: folders.keys.firstOrNull { raw.sameFolder(it, folder) } ?: folder

    /** Whether [folder] has [name] ignoring case; null when the folder isn't known. */
    @Synchronized
    fun has(folder: String, name: String): Boolean? = folders[key(folder)]?.let { fold(name) in it }

    /** A listing starts; pass what this returns to [listed] once it is read, or has failed. */
    @Synchronized
    fun listing(): Int {
        listings++
        return addedSince.size
    }

    /** [folder]'s [listing] read, started at [since] ([listing]). */
    @Synchronized
    fun listed(folder: String, listing: Listing, since: Int) {
        val key = key(folder)
        if (listing is Listing.Listed) {
            val names = listing.nodes.groupingBy { fold(it.name) }.eachCountTo(HashMap())
            // Added while it was read: the listing may predate them
            addedSince.subList(since, addedSince.size).forEach { (at, name) ->
                if (at == folder || raw.sameFolder(at, folder)) names.putIfAbsent(name, 1)
            }
            folders[key] = names
        } else {
            folders.remove(key)
        }
        if (--listings == 0) addedSince.clear()
    }

    @Synchronized
    fun added(folder: String, name: String) {
        if (listings > 0) addedSince += folder to fold(name)
        folders[key(folder)]?.merge(fold(name), 1, Int::plus)
    }

    @Synchronized
    fun removed(folder: String, name: String) {
        val names = folders[key(folder)] ?: return
        val key = fold(name)
        val left = (names[key] ?: return) - 1
        if (left > 0) names[key] = left else names.remove(key)
    }

    @Synchronized
    fun renamed(from: String, name: String, to: String, newName: String) {
        removed(from, name)
        added(to, newName)
    }

    /** Something unexpected happened in [folder]: its names are listed again when next needed. */
    @Synchronized
    fun forget(folder: String) {
        folders.remove(key(folder))
    }

    private companion object {
        /** As [String.equals] with ignoreCase compares: each char upper-cased, then lower-cased. */
        fun fold(
            name: String,
        ) = buildString(name.length) { name.forEach { append(it.uppercaseChar().lowercaseChar()) } }
    }
}
