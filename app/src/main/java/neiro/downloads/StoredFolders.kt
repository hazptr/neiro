package neiro.downloads

import android.content.Context
import android.net.Uri
import com.hippo.unifile.UniFile
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.download.DownloadCache
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.data.download.Downloader
import eu.kanade.tachiyomi.source.Source
import neiro.details.sourceTitle
import neiro.migration.SafStorage
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.storage.service.StorageManager

@BindingContainer
@ContributesTo(AppScope::class)
object StorageBindings {

    /** The storage the downloads are on, and Local source's folder. */
    @Provides
    @SingleIn(AppScope::class)
    internal fun providesMoveFs(context: Context, location: DownloadLocation, storageManager: StorageManager): MoveFs =
        CheckedMoveFs(
            SafStorage(
                context,
                root = { location.root()?.uri?.toString() },
                localRoot = { storageManager.getLocalSourceDirectory()?.uri?.toString() },
            ),
        )
}

/**
 * The series' download folders: where one is, what it lists, and the download cache's entry for it. It doesn't know whose
 * a file is, so it deletes only what is [Taken], and folders that are empty. None of its functions takes a folder's lock: a caller that
 * changes something holds it.
 */
@Inject
@SingleIn(AppScope::class)
class StoredFolders internal constructor(
    private val context: Context,
    private val provider: DownloadProvider,
    private val cache: DownloadCache,
    private val downloader: Downloader,
    private val sourceManager: SourceManager,
    private val location: DownloadLocation,
    private val fs: MoveFs,
) {
    /** [source]'s folder for [title], by name. */
    internal fun ref(source: Source, title: String) =
        FolderRef(provider.getSourceDirName(source), provider.getMangaDirName(title))

    /** Where [ref] is now; null when it isn't there or can't be read. */
    internal fun place(ref: FolderRef): Place? = (fs.folder(ref) as? FolderAt.At)?.let { Place(ref, it.uri) }

    /** Whether [a] and [b] are one folder. */
    internal fun isSame(a: Place, b: Place): Boolean = fs.sameFolder(a.uri, b.uri)

    /** [dir]'s entries by name, without our own files in flight and the downloader's temporary folders. */
    internal fun listed(dir: UniFile): Map<String, UniFile>? = dir.listFiles()?.mapNotNull { file ->
        file.name?.takeIf(::isListed)?.let { it to file }
    }?.toMap()

    /** The names [listed] gives for the folder at [uri]. */
    internal fun listedNames(uri: String): Set<String>? =
        (fs.list(uri) as? Listing.Listed)?.nodes?.map { it.name }?.filterTo(HashSet(), ::isListed)

    internal fun isListed(name: String) = !name.startsWith('.') && !name.endsWith(Downloader.TMP_DIR_SUFFIX)

    /** Whether the queue is to download into the source folder [sourceDir], there into [seriesDir] unless null. */
    internal fun isQueued(sourceDir: String, seriesDir: String?): Boolean = downloader.queueState.value.any {
        provider.getSourceDirName(it.source).equals(sourceDir, ignoreCase = true) &&
            (seriesDir == null || provider.getMangaDirName(it.manga.sourceTitle).equals(seriesDir, ignoreCase = true))
    }

    /** Reads each of [folders]' manga (null: not in the cache) into the cache again from disk. */
    internal suspend fun refresh(vararg folders: Pair<UniFile?, Manga?>) {
        folders.forEach { (dir, manga) -> if (dir != null && manga != null) resync(manga, dir) }
    }

    /** Makes the cache's entry for [manga] match what [dir] holds now (Mihon's renew, without our own files). */
    private suspend fun resync(manga: Manga, dir: UniFile) {
        val listed = (fs.list(dir.uri.toString()) as? Listing.Listed)?.nodes ?: return
        cache.removeManga(manga)
        listed.filter { node ->
            !node.name.startsWith(OURS) &&
                !node.name.endsWith(Downloader.TMP_DIR_SUFFIX) &&
                (node.isDirectory || node.name.endsWith(".cbz"))
        }.forEach { cache.addChapter(it.name.withoutCbz, dir, manga) }
    }

    /** The installed and stub sources whose download folder is named [sourceDirName]. */
    private suspend fun sourcesOf(sourceDirName: String): List<Source> =
        (sourceManager.getOnlineSources() + sourceManager.getStubSources())
            .filter { provider.getSourceDirName(it).equals(sourceDirName, ignoreCase = true) }

    /**
     * Makes the cache's entry for the folder [ref] match the disk, for a folder no series of the database may name:
     * read again from disk, or dropped when it's gone. A folder of a source the app doesn't know isn't in the cache.
     */
    internal suspend fun resyncFolder(ref: FolderRef) {
        if (ref.isLocal) return
        val sources = sourcesOf(ref.source)
        if (sources.isEmpty()) return
        // The cache keys a folder by the name a title gives; a folder name that isn't one is renewed with the rest
        if (provider.getMangaDirName(ref.series) != ref.series) return cache.invalidateCache()
        val dir = when (val at = fs.folder(ref)) {
            is FolderAt.At -> UniFile.fromUri(context, Uri.parse(at.uri))

            FolderAt.Missing -> null

            // Dropped from the cache, its chapters would count as not downloaded, and a refresh would delete their rows
            FolderAt.Failed -> return
        }
        sources.forEach { source ->
            val manga = Manga.create().copy(source = source.id, title = ref.series)
            if (dir == null) cache.removeManga(manga) else resync(manga, dir)
        }
    }

    /**
     * Deletes the folder [ref] once it's empty (or gone), and its source folder after it when that is left empty too,
     * as a delete does; none the download queue is about to download into. Call holding the folder's lock.
     */
    internal suspend fun removeIfEmpty(ref: FolderRef) {
        if (!removeSeriesIfEmpty(ref)) return
        resyncFolder(ref)
        if (removeSourceIfEmpty(ref.source)) sourcesOf(ref.source).forEach { cache.removeSource(it) }
    }

    /** [removeIfEmpty]'s first folder, on disk only; whether it's gone. */
    internal fun removeSeriesIfEmpty(ref: FolderRef): Boolean {
        if (ref.isLocal || isQueued(ref.source, ref.series)) return false
        val at = place(ref) ?: return true
        return removeIfEmptyFolder(at.uri)
    }

    /** [removeIfEmpty]'s second folder, on disk only; whether it's deleted. */
    internal fun removeSourceIfEmpty(source: String): Boolean {
        val root = location.root()?.uri?.toString() ?: return false
        val uri = fs.child(root, source) ?: return false
        return !isQueued(source, null) && removeIfEmptyFolder(uri)
    }

    /** Deletes the folder at [uri] when a whole listing reads it empty. */
    internal fun removeIfEmptyFolder(uri: String): Boolean {
        val listed = fs.list(uri) as? Listing.Listed ?: return false
        if (listed.nodes.isNotEmpty()) return false
        val file = UniFile.fromUri(context, Uri.parse(uri)) ?: return false
        return file.delete()
    }

    /**
     * Deletes the folder [ref] with everything in it, in one storage call, when a listing of now has nothing in it but what
     * is [taken], and what was downloaded of a chapter so far where that goes too ([isUnfinishedToo]); whether it's gone.
     * None the download queue is about to download into ([isQueued]). Call holding the folder's lock.
     */
    internal fun deleteFolder(ref: FolderRef, taken: Taken, isUnfinishedToo: Boolean): Boolean {
        val names = names(ref)?.filterNot { isUnfinishedToo && it.endsWith(Downloader.TMP_DIR_SUFFIX) } ?: return false
        if (!taken.isAllOf(names)) return false
        if (ref.isLocal || isQueued(ref.source, ref.series)) return false
        val root = location.root()?.uri?.toString() ?: return false
        val sourceUri = fs.child(root, ref.source) ?: return false
        return fs.delete(sourceUri, ref.series)
    }

    /**
     * Deletes [files] of the folder [ref] by their names, those of them that are [taken], a few side by side; [onFile] hears
     * of each whether it is gone. Call holding the folder's lock.
     */
    internal suspend fun delete(
        ref: FolderRef,
        files: Collection<String>,
        taken: Taken,
        onFile: (String, Boolean) -> Unit,
    ) {
        if (files.isEmpty()) return
        val at = place(ref) ?: return
        // An archive beside a folder of its name is one with it
        val keys = files.mapTo(HashSet(), ::collisionKey)
        val names = chapterEntries(at)?.filter { collisionKey(it) in keys } ?: files
        atOnce(names.filter { it in taken }) { name -> onFile(name, fs.delete(at.uri, name)) }
        resyncFolder(ref)
    }

    /** The names of all that is in the folder [ref]: none once it's gone, null when it couldn't be listed. */
    internal fun names(ref: FolderRef): List<String>? = when (val at = fs.folder(ref)) {
        is FolderAt.At -> (fs.list(at.uri) as? Listing.Listed)?.nodes?.map { it.name }
        FolderAt.Missing -> emptyList()
        FolderAt.Failed -> null
    }

    /** The chapter entries (folders and cbz) of the folder at [place]; null when it couldn't be listed. */
    internal fun chapterEntries(place: Place): List<String>? =
        (fs.list(place.uri) as? Listing.Listed)?.nodes?.filter(SizeIndex::isChapter)?.map { it.name }

    private companion object {
        /** What names of our own files in flight begin with. */
        const val OURS = ".neiro-"
    }
}
