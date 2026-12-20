package neiro.migration

import android.content.Context
import com.hippo.unifile.UniFile
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.download.DownloadCache
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.data.download.Downloader
import eu.kanade.tachiyomi.source.Source
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import logcat.LogPriority
import mihon.core.metro.AppCoroutineScope
import neiro.data.db.NeiroDb
import neiro.data.db.NeiroTables
import neiro.downloads.CheckedMoveFs
import neiro.downloads.DownloadLocation
import neiro.downloads.DownloadMoves
import neiro.downloads.FolderAt
import neiro.downloads.FolderKey
import neiro.downloads.FolderLocks
import neiro.downloads.FolderRef
import neiro.downloads.Listing
import neiro.downloads.MatchedRows
import neiro.downloads.MigratedRows
import neiro.downloads.MoveFs
import neiro.downloads.OpenJournal
import neiro.downloads.OpenJournals
import neiro.downloads.Place
import neiro.downloads.collisionKey
import neiro.downloads.validNames
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.storage.service.StorageManager
import java.util.concurrent.atomic.AtomicBoolean

private const val PREFIX = ".neiro-"

/**
 * The download folders' file work: the folder locks every writer of a download folder takes ([DownloadFolders]), the
 * one engine any download moves through ([moves], [DownloadMoves]), the recovery of what a stopped move left
 * ([recover]: its journals, then what Neiro up to 0.21.3.36 left, [LegacyLeftovers]), the sweep doing that for every
 * folder once after the app starts, and the download cache kept to what is on disk.
 */
@Inject
@SingleIn(AppScope::class)
class DownloadFiles(
    private val context: Context,
    private val provider: DownloadProvider,
    private val downloadCache: DownloadCache,
    private val downloadManager: DownloadManager,
    private val storageManager: StorageManager,
    private val sourceManager: SourceManager,
    private val mangaRepository: MangaRepository,
    private val chapterRepository: ChapterRepository,
    private val db: NeiroDb,
    ends: MigrationEnds,
    locals: neiro.explorer.LocalEnds,
    @AppCoroutineScope private val scope: CoroutineScope,
) {

    internal val locks: FolderLocks get() = DownloadFolders.locks

    internal val fs: MoveFs =
        CheckedMoveFs(
            SafStorage(
                context,
                root = { DownloadLocation.root(storageManager)?.uri?.toString() },
                localRoot = { storageManager.getLocalSourceDirectory()?.uri?.toString() },
            ),
        )

    internal val moves = DownloadMoves(fs, DbOpenJournals(db), MigratedRows::addRows, ends, MatchedRows::match, locals)

    /** The refs of the folders the running recoveries look at, by uri, for [chapterNames]. */
    private val recovering = java.util.concurrent.ConcurrentHashMap<String, FolderRef>()

    private val legacy = LegacyLeftovers(fs, ::chapterNames)

    private val swept = AtomicBoolean(false)
    private val sweepDone = CompletableDeferred<Unit>()

    /** [source]'s folder for [title], by name. */
    internal fun ref(source: Source, title: String) =
        FolderRef(provider.getSourceDirName(source), provider.getMangaDirName(title))

    /** Where [ref] is now; null when it isn't there or can't be read. */
    internal fun place(ref: FolderRef): Place? = (fs.folder(ref) as? FolderAt.At)?.let { Place(ref, it.uri) }

    private fun key(ref: FolderRef) = FolderKey(ref.source, ref.series)

    /**
     * Runs [block] holding the folder locks of [refs] and of the other folders their open journals use, so a recovery
     * of [refs] may settle those too. The wait can be cancelled.
     */
    internal suspend fun <T> withFolders(refs: Collection<FolderRef>, block: suspend () -> T): T {
        val all = refs.toSet() + moves.partners(refs)
        return locks.withFolders(all.map(::key), block)
    }

    /**
     * Runs [block] holding the lock of [manga]'s download folder when nothing works in it now: its lock is free and no
     * open journal uses it (files may be in flight there). False, without running it, otherwise.
     */
    internal suspend fun ifIdle(manga: Manga, block: suspend () -> Unit): Boolean {
        val ref = ref(sourceManager.getOrStub(manga.source), manga.title)
        val key = key(ref)
        return locks.tryWithFolders(listOf(key)) {
            val journals = moves.openJournalsOrNull() ?: return@tryWithFolders false
            if (journals.any {
                    key.conflicts(key(it.target)) || key.conflicts(key(it.origin))
                }
            ) {
                return@tryWithFolders false
            }
            block()
            true
        } == true
    }

    /** Waits for the sweep after the app started, starting it if it hasn't. */
    internal suspend fun awaitSweep() {
        sweepOnce()
        sweepDone.await()
    }

    /**
     * Settles the journals of [places] (and of the folders their open journals use), then what Neiro up to 0.21.3.36
     * left there. Call inside [withFolders] of the same folders. True when anything on disk changed; the cache is then
     * renewed.
     */
    internal suspend fun recover(vararg places: Place): Boolean {
        val refs = places.map { it.ref }
        val partners = moves.partners(refs).mapNotNull(::place)
        val all = (places.toList() + partners).distinctBy { it.ref }
        var touched = false
        all.forEach { recovering[it.uri] = it.ref }
        try {
            moves.recover(all, refs) { touched = true }
            places.forEach { if (legacy.recover(it.uri).isNotEmpty()) touched = true }
        } finally {
            all.forEach { recovering.remove(it.uri) }
        }
        if (touched) {
            logcat(LogPriority.INFO) { "Recovered interrupted download moves; renewing the download cache" }
            downloadCache.invalidateCache()
        }
        return touched
    }

    /**
     * The collision keys of the chapters of the series whose download folder [dir] is (a library series), for a
     * 0.21.3.36 batch note; null when no series is known for it.
     */
    private suspend fun chapterNames(dir: String): Set<String>? {
        val ref = recovering[dir] ?: return null
        val manga = mangaRepository.getFavorites().firstOrNull { manga ->
            provider.getSourceDirName(sourceManager.getOrStub(manga.source)).equals(ref.source, ignoreCase = true) &&
                provider.getMangaDirName(manga.title).equals(ref.series, ignoreCase = true)
        } ?: return null
        return chapterRepository.getChapterByMangaId(manga.id)
            .flatMapTo(HashSet()) { provider.validNames(it).map(::collisionKey) }
    }

    /**
     * Mihon's rename of a series folder [from] to [to], run as [block]: under both folders' locks, after recovering
     * [from], so only a move nothing can finish travels with it; the open journals' index follows the rename.
     */
    internal suspend fun <T> renamingSeries(from: FolderRef, to: FolderRef, block: suspend () -> T): T =
        withFolders(listOf(from, to)) {
            place(from)?.let { recover(it) }
            val result = block()
            if (from.series != to.series && fs.folder(to) is FolderAt.At) {
                moves.renamed { ref ->
                    val same = ref.source.equals(from.source, ignoreCase = true) &&
                        ref.series.equals(from.series, ignoreCase = true)
                    if (same) to else ref
                }
            }
            result
        }

    /** As [renamingSeries], for a source folder [from] renamed to [to]: every series folder in it first. */
    internal suspend fun <T> renamingSource(from: String, to: String, block: suspend () -> T): T {
        val inSource = moves.openJournals().flatMap { listOf(it.origin, it.target) }
            .filter { it.source.equals(from, ignoreCase = true) }
        val others = inSource.flatMap { ref -> moves.partners(listOf(ref)) }
            .filterNot { it.source.equals(from, ignoreCase = true) }
        val keys = listOf(FolderKey(from, null), FolderKey(to, null)) + others.map(::key)
        return locks.withFolders(keys) {
            seriesFolders(from).forEach { recover(it) }
            val result = block()
            if (from != to) {
                moves.renamed { ref -> if (ref.source.equals(from, ignoreCase = true)) ref.copy(source = to) else ref }
            }
            result
        }
    }

    /** The series folders in the source folder [source] that hold a `.neiro-` entry. */
    private fun seriesFolders(source: String): List<Place> {
        val root = DownloadLocation.root(storageManager)?.uri?.toString() ?: return emptyList()
        val sourceUri = (fs.list(root) as? Listing.Listed)?.nodes
            ?.firstOrNull { it.isDirectory && it.name.equals(source, ignoreCase = true) }
            ?.let { fs.child(root, it.name) }
            ?: return emptyList()
        return (fs.list(sourceUri) as? Listing.Listed)?.nodes.orEmpty()
            .filter { it.isDirectory && !it.name.startsWith(PREFIX) }
            .mapNotNull { series ->
                val uri = fs.child(sourceUri, series.name) ?: return@mapNotNull null
                val listed = (fs.list(uri) as? Listing.Listed)?.nodes ?: return@mapNotNull null
                if (listed.none { it.name.startsWith(PREFIX) }) return@mapNotNull null
                Place(FolderRef(source, series.name), uri)
            }
    }

    /**
     * In the background once per process after the app starts: settles every open journal, then the leftovers in every
     * series folder of the downloads folder and Local source's, so a move cut short never stays hidden. Each folder is
     * worked on under its lock. A download folder left empty is removed, and its source folder after it when that is
     * left empty too, unless the download queue may write there ([queued]). Moves wait for it to end.
     */
    fun sweepOnce() {
        if (!swept.compareAndSet(false, true)) return
        scope.launch(Dispatchers.IO) {
            try {
                sweep()
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e) { "Failed to recover interrupted download moves" }
            } finally {
                sweepDone.complete(Unit)
            }
        }
    }

    private suspend fun sweep() {
        // Open journals first, each with both its folders, wherever they are
        moves.openJournals().forEach { entry ->
            withFolders(listOf(entry.origin, entry.target)) {
                val places = listOfNotNull(place(entry.origin), place(entry.target)).toTypedArray()
                recoverIndexed(entry, *places)
            }
        }
        val root = DownloadLocation.root(storageManager)?.uri?.toString()
        val sources = root?.let { (fs.list(it) as? Listing.Listed)?.nodes }.orEmpty().filter { it.isDirectory }
        sources.forEach { sourceDir ->
            if (sourceDir.name.startsWith(PREFIX)) return@forEach
            var removed = false
            seriesFolders(sourceDir.name).forEach { place ->
                withFolders(listOf(place.ref)) {
                    recover(place)
                    if (!queued(place.ref.source, place.ref.series) && removeIfEmptyFolder(place.uri)) {
                        removed = true
                        logcat(LogPriority.INFO) { "Removed the emptied folder ${place.ref.series}" }
                    }
                }
            }
            if (removed) {
                locks.withFolders(listOf(FolderKey(sourceDir.name, null))) {
                    val uri = root?.let { fs.child(it, sourceDir.name) } ?: return@withFolders
                    if (!queued(sourceDir.name, null)) removeIfEmptyFolder(uri)
                }
            }
        }
        // Local source's folders: To Local's journals and what 0.21.3.36 left there (moves to Local), never removed
        val localRoot = storageManager.getLocalSourceDirectory()?.uri?.toString()
        if (localRoot != null) {
            (fs.list(localRoot) as? Listing.Listed)?.nodes.orEmpty()
                .filter { it.isDirectory && !it.name.startsWith(PREFIX) }
                .forEach { series ->
                    val uri = fs.child(localRoot, series.name) ?: return@forEach
                    val listed = (fs.list(uri) as? Listing.Listed)?.nodes ?: return@forEach
                    if (listed.none { it.name.startsWith(PREFIX) }) return@forEach
                    val place = Place(FolderRef.local(series.name), uri)
                    withFolders(listOf(place.ref)) { recover(place) }
                }
        }
    }

    /** Settles the open journal [entry], its folders at [places] (one may be missing). */
    private suspend fun recoverIndexed(entry: OpenJournal, vararg places: Place) {
        var touched = false
        places.forEach { recovering[it.uri] = it.ref }
        try {
            moves.recover(places.toList(), listOf(entry.origin, entry.target)) { touched = true }
        } finally {
            places.forEach { recovering.remove(it.uri) }
        }
        if (touched) downloadCache.invalidateCache()
    }

    /** Deletes the folder at [uri] when a whole listing reads it empty. */
    private fun removeIfEmptyFolder(uri: String): Boolean {
        val listed = fs.list(uri) as? Listing.Listed ?: return false
        if (listed.nodes.isNotEmpty()) return false
        val file = UniFile.fromUri(context, android.net.Uri.parse(uri)) ?: return false
        return file.delete()
    }

    /**
     * Whether the download queue holds a chapter that downloads into the source folder [sourceDirName] (and the series
     * folder [mangaDirName], unless null).
     */
    private fun queued(sourceDirName: String, mangaDirName: String?): Boolean =
        downloadManager.queueState.value.any { download ->
            provider.getSourceDirName(download.source).equals(sourceDirName, ignoreCase = true) &&
                (
                    mangaDirName == null ||
                        provider.getMangaDirName(download.manga.title).equals(mangaDirName, ignoreCase = true)
                    )
        }

    /** Makes the cache's entry for [manga] match what [dir] holds now (Mihon's renew, without our own files). */
    private suspend fun resync(manga: Manga, dir: UniFile) {
        val listed = (fs.list(dir.uri.toString()) as? Listing.Listed)?.nodes ?: return
        downloadCache.removeManga(manga)
        listed.filter { node ->
            !node.name.startsWith(PREFIX) &&
                !node.name.endsWith(Downloader.TMP_DIR_SUFFIX) &&
                (node.isDirectory || node.name.endsWith(".cbz"))
        }.forEach { downloadCache.addChapter(cacheName(it.name), dir, manga) }
    }

    /** Reads each of [folders]' manga (null: not in the cache) into the cache again from disk. */
    internal suspend fun refresh(vararg folders: Pair<UniFile?, Manga?>) {
        folders.forEach { (dir, manga) -> if (dir != null && manga != null) resync(manga, dir) }
    }

    /** The installed and stub sources whose download folder is named [sourceDirName]. */
    internal suspend fun sourcesOf(sourceDirName: String): List<Source> =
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
        if (provider.getMangaDirName(ref.series) != ref.series) return downloadCache.invalidateCache()
        val dir = place(ref)?.let { UniFile.fromUri(context, android.net.Uri.parse(it.uri)) }
        sources.forEach { source ->
            val manga = Manga.create().copy(source = source.id, title = ref.series)
            if (dir == null) downloadCache.removeManga(manga) else resync(manga, dir)
        }
    }

    /**
     * Deletes the folder [ref] once it's empty (or gone), and its source folder after it when that is left empty too,
     * as [removeIfEmpty] does; none the download queue is about to download into. Call holding the folder's lock.
     */
    internal suspend fun removeIfEmpty(ref: FolderRef) {
        if (ref.isLocal || queued(ref.source, ref.series)) return
        val at = place(ref)
        if (at != null && !removeIfEmptyFolder(at.uri)) return
        resyncFolder(ref)
        val root = DownloadLocation.root(storageManager)?.uri?.toString() ?: return
        val sourceUri = fs.child(root, ref.source) ?: return
        if (!queued(ref.source, null) && removeIfEmptyFolder(sourceUri)) {
            sourcesOf(ref.source).forEach { downloadCache.removeSource(it) }
        }
    }

    /**
     * Deletes the folder [ref] with everything in it, in one storage call; whether it's gone. None the download queue
     * is about to download into ([queued]): false without a call. Call holding the folder's lock.
     */
    internal fun deleteFolder(ref: FolderRef): Boolean {
        if (ref.isLocal || queued(ref.source, ref.series)) return false
        val root = DownloadLocation.root(storageManager)?.uri?.toString() ?: return false
        val sourceUri = fs.child(root, ref.source) ?: return false
        return fs.delete(sourceUri, ref.series)
    }

    /** The cache knows an archive by its name without `.cbz`. */
    private fun cacheName(fileName: String) =
        if (fileName.endsWith(".cbz", ignoreCase = true)) fileName.dropLast(4) else fileName

    /**
     * Deletes [manga]'s download folder once it's empty, and the source's folder after it, like a delete does. Only
     * ever an empty folder, and none the download queue is about to download into ([queued]). Call holding the
     * series' folder lock.
     */
    internal suspend fun removeIfEmpty(manga: Manga, source: Source, mangaDir: UniFile) {
        val sourceDirName = provider.getSourceDirName(source)
        if (queued(sourceDirName, provider.getMangaDirName(manga.title))) return
        if (!removeIfEmptyFolder(mangaDir.uri.toString())) return
        downloadCache.removeManga(manga)
        val sourceDir = provider.findSourceDir(source) ?: return
        if (!queued(sourceDirName, null) && removeIfEmptyFolder(sourceDir.uri.toString())) {
            downloadCache.removeSource(source)
        }
    }
}

/** [OpenJournals] in [NeiroTables.OpenJournal]: each write a committed transaction. */
internal class DbOpenJournals(private val db: NeiroDb) : OpenJournals {

    override suspend fun all(): List<OpenJournal>? = try {
        db.query("SELECT entry FROM neiro_open_journal") { OpenJournal.decode(getString(0)!!) }.filterNotNull()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        logcat(LogPriority.ERROR, e) { "Couldn't read the open journals" }
        null
    }

    override suspend fun put(entry: OpenJournal): Boolean = writing { write(entry) }

    override suspend fun remove(id: String): Boolean =
        writing { db.execute("DELETE FROM neiro_open_journal WHERE id = ?", id) }

    override suspend fun putAfter(entry: OpenJournal, block: suspend () -> Boolean): Boolean = try {
        db.transaction {
            // A throw rolls back what the block wrote
            if (!block()) throw NotAdded()
            write(entry)
        }
        true
    } catch (e: NotAdded) {
        false
    }

    private suspend fun write(entry: OpenJournal) {
        db.execute(
            "INSERT INTO neiro_open_journal(id, entry) VALUES (?, ?) ON CONFLICT(id) DO UPDATE SET entry = excluded.entry",
            entry.id,
            entry.encode(),
        )
    }

    private inline fun writing(block: () -> Unit): Boolean = try {
        block()
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        logcat(LogPriority.ERROR, e) { "Couldn't write the open journals" }
        false
    }

    private class NotAdded : Exception()
}
