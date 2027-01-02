package neiro.downloads

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import logcat.LogPriority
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
 * chapters downloaded since ([folder]).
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

/** The sizes of the downloads, as last read: [SizeIndex] of the folder they are in now. */
@Inject
@SingleIn(AppScope::class)
class DownloadSizes internal constructor(
    context: Context,
    private val folders: StoredFolders,
    private val location: DownloadLocation,
    private val fs: MoveFs,
) {
    private val index = SizeIndexFile(File(context.noBackupFilesDir, "neiro_download_sizes.json"))

    /** Null when the downloads folder was never read for them. */
    internal fun read(): SizeIndex? = index.read()

    /** Reads the whole downloads folder; false when it can't be read, and nothing changed. */
    internal fun scan(): Boolean {
        val root = location.root()?.uri?.toString() ?: return false
        index.write(SizeIndex.scan(fs, root, index.read()) ?: return false)
        return true
    }

    /** Lists the folders [refs] again. The index is written once. */
    internal fun refresh(refs: Collection<FolderRef>) {
        val known = index.read()
        val listed = refs.mapNotNull { ref ->
            val at = folders.place(ref) ?: return@mapNotNull ref to null
            SizeIndex.folder(fs, at.uri, ref, known?.of(ref))?.let { ref to it }
        }
        if (listed.isNotEmpty()) index.update { listed.fold(it) { sizes, (ref, folder) -> sizes.with(ref, folder) } }
    }
}
