package neiro.explorer

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import logcat.LogPriority
import neiro.downloads.FolderRef
import neiro.downloads.Listing
import neiro.downloads.MoveFs
import neiro.downloads.Node
import neiro.downloads.isCbz
import neiro.downloads.withoutCbz
import tachiyomi.core.common.util.system.logcat
import java.io.File

/** A series folder's chapter entries (as named on disk) and their sizes, -1 where one couldn't be read. */
@Serializable
internal data class IndexedFolder(val source: String, val series: String, val entries: Map<String, Long>) {
    val ref: FolderRef get() = FolderRef(source, series)

    /** The entry the download index names [cacheName] (an archive without `.cbz`). */
    fun entryOf(cacheName: String): String? =
        "$cacheName.cbz".takeIf { it in entries } ?: cacheName.takeIf { it in entries }
}

/**
 * The downloads folder as the explorer last read it: every series folder, of known sources or not, with its chapters'
 * sizes. Rebuilt with each download index rebuild ([scan]); the only other reads are of folders a verb changed and of
 * chapters downloaded since ([measure]).
 */
@Serializable
internal data class SizeIndex(val folders: List<IndexedFolder> = emptyList()) {

    private val byRef: Map<FolderRef, IndexedFolder> by lazy {
        folders.associateBy { FolderRef(it.source.lowercase(), it.series.lowercase()) }
    }

    fun of(ref: FolderRef): IndexedFolder? = byRef[FolderRef(ref.source.lowercase(), ref.series.lowercase())]

    /** With [folder] in place of the one of its name ([entries] empty: without it). */
    fun with(ref: FolderRef, folder: IndexedFolder?): SizeIndex {
        val others = folders.filterNot {
            it.source.equals(ref.source, ignoreCase = true) && it.series.equals(ref.series, ignoreCase = true)
        }
        return SizeIndex(if (folder == null || folder.entries.isEmpty()) others else others + folder)
    }

    companion object {
        /** Whether [node] is a chapter as the download index takes one: a folder or a cbz, not ours, not in progress. */
        fun isChapter(node: Node): Boolean =
            !node.name.startsWith('.') && !node.name.endsWith(TMP_SUFFIX) && (node.isDirectory || node.name.isCbz)

        /**
         * One listing of the series folder at [uri] ([ref]); a chapter folder's size is taken from [previous] while its
         * name is there, else tallied. Null when the folder couldn't be listed.
         */
        fun folder(fs: MoveFs, uri: String, ref: FolderRef, previous: IndexedFolder?): IndexedFolder? {
            val nodes = (fs.list(uri) as? Listing.Listed)?.nodes ?: return null
            val entries = nodes.filter(::isChapter).associate { node ->
                val size = when {
                    !node.isDirectory -> node.size
                    else -> previous?.entries?.get(node.name)?.takeIf { it >= 0 }
                        ?: fs.identity(uri, node.name)?.bytes ?: -1
                }
                node.name to size
            }
            return IndexedFolder(ref.source, ref.series, entries)
        }

        /** Every series folder under the downloads folder [root], sizes reused from [previous]; null when unlistable. */
        fun scan(fs: MoveFs, root: String, previous: SizeIndex?): SizeIndex? {
            val sources = (fs.list(root) as? Listing.Listed)?.nodes ?: return null
            val folders = sources.filter { it.isDirectory && !it.name.startsWith('.') }.flatMap { source ->
                val sourceUri = fs.child(root, source.name) ?: return@flatMap emptyList()
                val series = (fs.list(sourceUri) as? Listing.Listed)?.nodes.orEmpty()
                series.filter { it.isDirectory && !it.name.startsWith('.') }.mapNotNull { node ->
                    val uri = fs.child(sourceUri, node.name) ?: return@mapNotNull null
                    val ref = FolderRef(source.name, node.name)
                    folder(fs, uri, ref, previous?.of(ref))?.takeIf { it.entries.isNotEmpty() }
                }
            }
            return SizeIndex(folders)
        }

        /**
         * The sizes of the chapters [cacheNames] (as the download index names them) in the folder at [uri], each looked
         * up on its own: an archive, else a folder. Entry name to size; a name found as neither is left out.
         */
        fun measure(fs: MoveFs, uri: String, cacheNames: Collection<String>): Map<String, Long> =
            cacheNames.mapNotNull { name ->
                val cbz = "$name.cbz"
                fs.identity(uri, cbz)?.let { return@mapNotNull cbz to it.size.coerceAtLeast(0) }
                fs.identity(uri, name)?.let { name to it.bytes.coerceAtLeast(0) }
            }.toMap()

        private const val TMP_SUFFIX = "_tmp"
    }
}

/** [SizeIndex] in a file of the app's own, written whole (a new file renamed over the old one). */
internal class SizeIndexFile(private val file: File) {

    @Volatile
    private var cached: SizeIndex? = null

    /** The index; null when none was ever written. */
    @Synchronized
    fun read(): SizeIndex? {
        cached?.let { return it }
        if (!file.exists()) return null
        return try {
            json.decodeFromString(SizeIndex.serializer(), file.readText()).also { cached = it }
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "The downloads size index couldn't be read" }
            null
        }
    }

    @Synchronized
    fun write(index: SizeIndex) {
        cached = index
        try {
            val part = File(file.parentFile, file.name + ".part")
            part.writeText(json.encodeToString(SizeIndex.serializer(), index))
            if (!part.renameTo(file)) part.delete()
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "The downloads size index couldn't be written" }
        }
    }

    /** Changes the index (none yet: an empty one) by [change]. */
    @Synchronized
    fun update(change: (SizeIndex) -> SizeIndex) = write(change(read() ?: SizeIndex()))

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
    }
}

/** [cacheName] as the index's entry for it in [folder], `.cbz` added when the entry is an archive. */
internal fun IndexedFolder?.diskName(cacheName: String): String = this?.entryOf(cacheName) ?: cacheName

/** The download index's name for the entry [name]: an archive without `.cbz`. */
internal val String.cacheName: String get() = withoutCbz
