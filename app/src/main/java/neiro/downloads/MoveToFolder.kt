package neiro.downloads

import eu.kanade.tachiyomi.data.download.Downloader
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File

/** Downloads couldn't be moved: for want of [space], or, null, as the storage refused. */
internal class NotMovedException(val space: Long? = null) : Exception()

/**
 * What was settled of a move to the folder [target], one line each, written before the copy it is about: on the next
 * start a copy cut short is made again, and calling the move off deletes only what it made.
 */
internal class MoveRecord(private val file: File) {

    /** A chapter as it was in the app's own storage; [ours]: copied, else the folder had it already. */
    data class Entry(val ours: Boolean, val identity: Identity)

    private val all = LinkedHashMap<String, Entry>()

    var target: String? = null
        private set

    val entries: Map<String, Entry> get() = all

    init {
        // A line without its end was cut short
        val lines = if (file.exists()) file.readText().split('\n').dropLast(1) else emptyList()
        target = lines.firstOrNull()
        lines.drop(1).forEach { line ->
            val parts = line.split('\t', limit = 5)
            val numbers = parts.drop(1).take(3).mapNotNull { it.toLongOrNull() }
            if (parts.size < 5 || numbers.size < 3) return@forEach
            val entry = Entry(parts[0] == OURS, Identity(numbers[0], numbers[1].toInt(), numbers[2]))
            if (parts[0] == GONE) all.remove(parts[4]) else all[parts[4]] = entry
        }
    }

    fun start(target: String) {
        all.clear()
        this.target = target
        file.writeText("$target\n")
    }

    fun put(path: String, entry: Entry) {
        all[path] = entry
        append(if (entry.ours) OURS else THEIRS, path, entry.identity)
    }

    fun remove(path: String) {
        all.remove(path)?.let { append(GONE, path, it.identity) }
    }

    fun clear() {
        all.clear()
        target = null
        file.delete()
    }

    private fun append(kind: String, path: String, identity: Identity) =
        file.appendText("$kind\t${identity.size}\t${identity.files}\t${identity.bytes}\t$path\n")

    private companion object {
        const val OURS = "+"
        const val THEIRS = "="
        const val GONE = "-"
    }
}

/**
 * Moves the downloads folder in the app's own storage to one in the folder the user picked: all of it is copied while
 * the app goes on using its own ([copy]), then the app is switched over ([finish]) and its own is deleted ([clear]). So
 * at any moment every download is whole in the one place the app looks. What the folder has already stays as it is.
 *
 * [folder] runs its block holding the lock of a series folder, with no migration left half way in it; [folders] holding
 * those of whole source folders.
 */
internal class MoveToFolder(
    private val raw: RawStorage,
    private val record: MoveRecord,
    private val folder: suspend (FolderRef, suspend () -> Unit) -> Unit,
    private val folders: suspend (List<FolderKey>, suspend () -> Unit) -> Unit,
    private val freeSpace: (String) -> Long?,
    private val onShare: (Float) -> Unit = {},
) {
    private val fs = CheckedMoveFs(raw)

    /** Copied or found there by this run, not looked at again. */
    private val settled = HashMap<String, Identity>()
    private val seen = HashSet<String>()
    private var bytes = 0L
    private var total = 0L

    /** Copies everything in [own] to [target] that isn't there. */
    suspend fun copy(own: String, target: String) {
        if (record.target != target) {
            record.target?.let { undo(it) }
            record.start(target)
        }
        settled.clear()
        bytes = 0
        measure(own, target)
        eachSeries(own) { ref, uri -> folder(ref) { copySeries(ref, uri, target) } }
    }

    /** Copies what changed since, then, with nothing else at work in [own], runs [switch]. */
    suspend fun finish(own: String, target: String, switch: suspend () -> Unit) {
        folders(directories(own).map { FolderKey(it, null) }) {
            seen.clear()
            eachSeries(own) { ref, uri -> copySeries(ref, uri, target) }
            (record.entries.keys - seen).forEach { path ->
                takeBack(target, path)
                record.remove(path)
            }
            switch()
        }
    }

    /** Deletes [own]'s downloads, all of them in [target]; one that came in just before the switch is copied first. */
    suspend fun clear(own: String, target: String) {
        settled.clear()
        eachSeries(own) { ref, uri ->
            folder(ref) {
                entries(uri).forEach { node ->
                    currentCoroutineContext().ensureActive()
                    // A recorded one that differs is half deleted
                    val isNew = "${ref.path}/${node.name}" !in record.entries
                    if (isNew && !node.name.endsWith(Downloader.TMP_DIR_SUFFIX)) settle(ref, uri, node, target)
                    if (!fs.delete(uri, node.name)) throw NotMovedException()
                }
                removeIfEmpty(own, ref)
            }
        }
        // Left by a start that was cut short
        directories(own).forEach { source ->
            if (raw.child(own, source)?.let(::entries)?.isEmpty() == true) fs.delete(own, source)
        }
        record.clear()
    }

    /** Deletes the copies in [target], those still as they were made. */
    suspend fun undo(target: String) {
        record.entries.keys.toList().forEach { path ->
            currentCoroutineContext().ensureActive()
            takeBack(target, path)
        }
        record.clear()
    }

    private val FolderRef.path get() = "$source/$series"

    private fun entries(uri: String): List<Node> = when (val listing = raw.list(uri)) {
        is Listing.Listed -> listing.nodes
        Listing.Missing -> emptyList()
        Listing.Failed -> throw NotMovedException()
    }

    private fun directories(uri: String) = entries(uri).filter { it.isDirectory }.map { it.name }

    private fun identity(folder: String, name: String) = fs.identity(folder, name) ?: throw NotMovedException()

    private val Identity.weight get() = if (size >= 0) size else bytes

    private suspend fun eachSeries(own: String, block: suspend (FolderRef, String) -> Unit) {
        directories(own).forEach { source ->
            val sourceUri = raw.child(own, source) ?: return@forEach
            directories(sourceUri).forEach { series ->
                raw.child(sourceUri, series)?.let { block(FolderRef(source, series), it) }
            }
        }
    }

    private fun toCopy(uri: String) = entries(uri).filterNot { it.name.endsWith(Downloader.TMP_DIR_SUFFIX) }

    private suspend fun measure(own: String, target: String) {
        total = 0
        var needed = 0L
        eachSeries(own) { ref, uri ->
            toCopy(uri).forEach { node ->
                val identity = identity(uri, node.name)
                total += identity.weight
                if (record.entries["${ref.path}/${node.name}"]?.identity != identity) needed += identity.weight
            }
        }
        if (needed == 0L) return
        val free = freeSpace(target) ?: return
        if (free < needed + SPARE) throw NotMovedException(needed + SPARE - free)
    }

    private suspend fun copySeries(ref: FolderRef, uri: String, target: String) = toCopy(uri).forEach { node ->
        currentCoroutineContext().ensureActive()
        seen += "${ref.path}/${node.name}"
        settle(ref, uri, node, target)
    }

    /** Has [node] of [uri] in [target]'s folder [ref]. */
    private fun settle(ref: FolderRef, uri: String, node: Node, target: String) {
        val path = "${ref.path}/${node.name}"
        val identity = identity(uri, node.name)
        if (settled[path] == identity) return
        val to = directory(directory(target, ref.source), ref.series)
        val there = entries(to).firstOrNull { it.name.chapterKey == node.name.chapterKey }?.name
        val known = record.entries[path]
        val isOurs = known?.ours == true && there == node.name
        when {
            // Of an empty folder nothing can be read
            there != null && !isOurs && identity.weight > 0 && identity(to, there).weight == 0L -> {
                replace(uri, node.name, to, there, path, identity)
            }
            there != null && !isOurs -> record.put(path, MoveRecord.Entry(ours = false, identity))
            there == null || known?.identity != identity || identity(to, there) != identity ->
                replace(uri, node.name, to, there, path, identity)
        }
        settled[path] = identity
        bytes += identity.weight
        if (total > 0) onShare((bytes.toFloat() / total).coerceAtMost(1f))
    }

    private fun replace(from: String, name: String, to: String, there: String?, path: String, identity: Identity) {
        record.put(path, MoveRecord.Entry(ours = true, identity))
        if (there != null && !fs.delete(to, there)) throw NotMovedException()
        if (entries(to).any { it.name == PART } && !fs.delete(to, PART)) throw NotMovedException()
        val copied = fs.copy(from, name, to, PART) && fs.rename(to, PART, name)
        if (!copied) throw NotMovedException()
    }

    /** The folder [name] in [parent], made when it isn't there. */
    private fun directory(parent: String, name: String): String {
        val there = entries(parent).firstOrNull { it.isDirectory && it.name.equals(name, ignoreCase = true) }?.name
        val made = there ?: raw.createDirectory(parent, name)?.also {
            if (it != name) {
                raw.delete(parent, it)
                throw NotMovedException()
            }
        }
        return made?.let { raw.child(parent, it) } ?: throw NotMovedException()
    }

    /** Deletes the copy at [path] of [target] when it is one, and the folders it leaves empty. */
    private fun takeBack(target: String, path: String) {
        val entry = record.entries[path]?.takeIf { it.ours } ?: return
        val (source, series, name) = path.split('/', limit = 3)
        val parent = existing(target, source) ?: return
        val folder = existing(parent, series) ?: return
        val names = entries(folder).map { it.name }
        if (PART in names) fs.delete(folder, PART)
        if (name in names && fs.identity(folder, name) == entry.identity) fs.delete(folder, name)
        removeIfEmpty(target, FolderRef(source, series))
    }

    private fun existing(parent: String, name: String): String? =
        entries(parent).firstOrNull { it.isDirectory && it.name.equals(name, ignoreCase = true) }
            ?.let { raw.child(parent, it.name) }

    private fun removeIfEmpty(root: String, ref: FolderRef) {
        val source = existing(root, ref.source) ?: return
        listOf(source to ref.series, root to ref.source).forEach { (parent, name) ->
            val uri = existing(parent, name) ?: return@forEach
            if (entries(uri).isNotEmpty()) return
            fs.delete(parent, name)
        }
    }

    private companion object {
        /** A copy under way; one at a time, and no name of a chapter. */
        const val PART = ".neiro${Downloader.TMP_DIR_SUFFIX}"

        /** Left free. */
        const val SPARE = 100L * 1024 * 1024

        /** A chapter is one download, as a folder or as an archive. */
        val String.chapterKey get() = removeSuffix(".cbz").lowercase()
    }
}
