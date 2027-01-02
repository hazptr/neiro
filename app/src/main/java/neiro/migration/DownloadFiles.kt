package neiro.migration

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.download.DownloadCache
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.data.download.model.Download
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
import neiro.details.asGiven
import neiro.details.sourceTitle
import neiro.downloads.ChapterFiles
import neiro.downloads.DownloadIndex
import neiro.downloads.DownloadLocation
import neiro.downloads.DownloadMoves
import neiro.downloads.FolderAt
import neiro.downloads.FolderFiles
import neiro.downloads.FolderKey
import neiro.downloads.FolderLocks
import neiro.downloads.FolderRef
import neiro.downloads.Known
import neiro.downloads.Listing
import neiro.downloads.LocalEnds
import neiro.downloads.MatchedRows
import neiro.downloads.MigratedRows
import neiro.downloads.MoveFile
import neiro.downloads.MoveFs
import neiro.downloads.OpenJournal
import neiro.downloads.OpenJournals
import neiro.downloads.Place
import neiro.downloads.SeriesRef
import neiro.downloads.StoredFolders
import neiro.downloads.collisionKey
import neiro.downloads.guarded
import neiro.downloads.isCbz
import neiro.downloads.key
import neiro.downloads.listed
import neiro.downloads.ownNames
import neiro.downloads.validNames
import neiro.downloads.withCbz
import neiro.downloads.withoutCbz
import neiro.library.SeriesKey
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.repository.MangaRepository
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.storage.service.StorageManager
import java.util.concurrent.atomic.AtomicBoolean

private const val PREFIX = ".neiro-"

/**
 * Runs [settle] on each series folder in [parent] (named by [ref]) that holds a `.neiro-` entry. True when every folder
 * could be listed and none holds one any more.
 */
internal suspend fun walkLeftovers(
    fs: MoveFs,
    parent: String,
    ref: (String) -> FolderRef,
    settle: suspend (Place) -> Unit,
): Boolean {
    fun holds(uri: String): Boolean? = when (val listing = fs.list(uri)) {
        is Listing.Listed -> listing.nodes.any { it.name.startsWith(PREFIX) }
        Listing.Missing -> false
        Listing.Failed -> null
    }
    val series = (fs.list(parent) as? Listing.Listed)?.nodes ?: return false
    var clean = true
    series.filter { it.isDirectory && !it.name.startsWith(PREFIX) }.forEach { folder ->
        val uri = fs.child(parent, folder.name)
        val left = uri?.let(::holds)
        if (uri != null && left == true) {
            settle(Place(ref(folder.name), uri))
            if (holds(uri) != false) clean = false
        } else if (left == null) {
            clean = false
        }
    }
    return clean
}

/**
 * The download folders' file work: the folder locks every writer of a download folder takes ([DownloadFolders]), the
 * one engine any download moves through ([moves], [DownloadMoves]), the recovery of what a stopped move left
 * ([recover]: its journals, then what Neiro up to 0.21.3.36 left, [LegacyLeftovers]), the sweep doing that for every
 * folder after the app starts, and the download cache kept to what is on disk.
 */
@Inject
@SingleIn(AppScope::class)
class DownloadFiles internal constructor(
    private val provider: DownloadProvider,
    private val downloadCache: DownloadCache,
    private val downloadManager: DownloadManager,
    private val folders: StoredFolders,
    private val fs: MoveFs,
    private val chapterFiles: ChapterFiles,
    private val storageManager: StorageManager,
    private val location: DownloadLocation,
    private val sourceManager: SourceManager,
    private val mangaRepository: MangaRepository,
    private val chapterRepository: ChapterRepository,
    private val db: NeiroDb,
    preferenceStore: PreferenceStore,
    ends: MigrationEnds,
    locals: LocalEnds,
    @AppCoroutineScope private val scope: CoroutineScope,
) {

    internal val locks: FolderLocks get() = DownloadFolders.locks

    internal val moves = DownloadMoves(
        fs,
        DbOpenJournals(db),
        MigratedRows::addRows,
        ends,
        MatchedRows::match,
        locals,
        owners = { folder, named, gone ->
            provider.neiroIndex.change(DownloadIndex.folderKey(folder.source, folder.series), named, gone)
        },
        awaitSources = { val _ = sourceManager.getOnlineSources() },
    )

    /** The refs of the folders the running recoveries look at, by uri, for [chapterNames]. */
    private val recovering = java.util.concurrent.ConcurrentHashMap<String, FolderRef>()

    private val legacy = LegacyLeftovers(fs, ::chapterNames)

    /** The downloads folder and Local source's as last walked whole with nothing left ([sweepOnce]). */
    private val walked = preferenceStore.getString(Preference.appStateKey("neiro_downloads_walked"), "")

    private val swept = AtomicBoolean(false)
    private val sweepDone = CompletableDeferred<Unit>()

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
        val ref = folders.ref(sourceManager.getOrStub(manga.source), manga.sourceTitle)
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

    /** Waits until the download index can say what a series has ([DownloadCache.awaitIndex]). */
    internal suspend fun awaitIndex() = downloadCache.awaitIndex()

    /** Whether [manga], of which the index has no downloads, surely has none: one that isn't complete can't say. */
    internal suspend fun hasNone(manga: Manga, source: Source): Boolean {
        if (chapterFiles.isListed(manga)) return true
        val folder = provider.findMangaDir(manga.sourceTitle, source) ?: return !chapterFiles.hasKnown(manga)
        val names = folder.listed()?.mapNotNull { it.name }?.filterTo(HashSet(), folders::isListed) ?: return false
        return chapterFiles.look(manga, names).count(names, SeriesKey.of(manga)) == 0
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
        val partners = moves.partners(refs).mapNotNull(folders::place)
        val all = (places.toList() + partners).distinctBy { it.ref }
        var touched = false
        walkAgainIfGone(refs + all.map { it.ref })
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
                provider.getMangaDirName(manga.sourceTitle).equals(ref.series, ignoreCase = true)
        } ?: return null
        return chapterRepository.getChapterByMangaId(manga.id)
            .flatMapTo(HashSet()) { provider.validNames(it).map(::collisionKey) }
    }

    /**
     * Before [manga] is saved with the new [title]: looks whose the files in its folder and in the one it comes to are.
     * After that the rows say that its chapters are in the new one, and a file there of a name both have is unclear.
     *
     * Either may have files of a series that left the library: without an owner they would go to [manga] by their name, or
     * with its folder, and be deleted with its chapters. One there that fits no chapter isn't [manga]'s either
     * ([ChapterFiles.keepFrom]).
     */
    internal suspend fun beforeRenaming(manga: Manga, title: String) {
        val source = sourceManager.getOrStub(manga.source)
        val refs = listOf(folders.ref(source, manga.sourceTitle), folders.ref(source, title))
        if (refs[0].series.equals(refs[1].series, ignoreCase = true)) return
        refs.zip(listOf(manga.sourceTitle, title)).forEach { (ref, called) ->
            // What can't be listed now may be again when the files are moved
            val names =
                folders.place(ref)?.let { folders.listedNames(it.uri) }
                    ?: downloadCache.chapterDirNames(called, manga.source)
            chapterFiles.look(ref.key, names.orEmpty())
            if (ref == refs[1]) chapterFiles.keepFrom(manga, ref.key, names.orEmpty())
        }
    }

    /**
     * Mihon's rename of the folder of [manga], by its old title, to the one for [title], run as [block]: under both
     * folders' locks, after recovering the old one, so only a move nothing can finish travels with it; the open journals'
     * index and the [DownloadIndex] follow the rename. Where either is another series' too, or something in the old one
     * may be another's, its files move instead.
     */
    internal suspend fun renamingSeries(manga: Manga, source: Source, title: String, block: suspend () -> Unit) {
        val from = folders.ref(source, manga.sourceTitle)
        val to = folders.ref(source, title)
        withFolders(listOf(from, to)) {
            val place = folders.place(from)
            if (place != null) {
                val _ = recover(place)
            }
            if (from.series.equals(to.series, ignoreCase = true) || place == null) return@withFolders block()
            val listed = folders.listedNames(place.uri)
            val files = chapterFiles.look(manga, listed.orEmpty())
            val isWhole = chapterFiles.leaving(manga, listed ?: files.all.map { it.name }).isFolder
            if (fs.folder(to) != FolderAt.Missing || !isWhole) {
                return@withFolders moveSeries(manga, source, title, place, files)
            }
            val (old, new) = listOf(from, to).map { DownloadIndex.folderKey(it.source, it.series) }
            provider.neiroIndex.renamingFolders({ key -> new.takeIf { key == old } }) {
                block()
                fs.folder(to) is FolderAt.At
            }
            if (fs.folder(to) !is FolderAt.At) return@withFolders
            moves.renamed { ref ->
                val same = ref.source.equals(from.source, ignoreCase = true) &&
                    ref.series.equals(from.series, ignoreCase = true)
                if (same) to else ref
            }
        }
    }

    /**
     * Moves the [files] of [manga] at [from] into the folder of its new [title], each named so that it can't be taken for
     * another's there. What may be another's stays ([ChapterFiles.leaving]), and so does what can't be moved.
     */
    private suspend fun moveSeries(manga: Manga, source: Source, title: String, from: Place, files: FolderFiles) {
        cancelQueued { it.manga.id == manga.id }
        val renamed = manga.asGiven().copy(title = title)
        val dir = provider.getMangaDir(title, source).getOrNull() ?: return
        val there = folders.listedNames(dir.uri.toString()) ?: return
        // Before its title was saved this folder may not have been listed
        chapterFiles.keepFrom(manga, DownloadIndex.folderKey(from.ref.source, dir.name.orEmpty()), there)
        val _ = chapterFiles.look(renamed, there)
        val nameOf = chapterFiles.namer(renamed)
        val chapters = chapterRepository.getChapterByMangaId(manga.id).associateBy { it.url }
        val moving = chapterFiles.leaving(manga, folders.listedNames(from.uri).orEmpty()).files.map { name ->
            val file = files[name]
            val address = file?.chapter
                ?: return@map MoveFile(
                    name,
                    name,
                    row = null,
                    known = file?.known ?: Known.NOBODY,
                    // One that fitted none of its chapters may fit one of another's there
                    mayBe = file?.mayBe.orEmpty().ifEmpty { setOf(SeriesKey.of(manga)) },
                )
            val chapter = chapters[address.chapter]
            val isOwn = chapter == null || provider.ownNames(chapter).any { it.withoutCbz == name.withoutCbz }
            val final = if (isOwn) name else nameOf(chapter, null).withCbz(name.isCbz)
            MoveFile(name, final, row = null, chapter = address.chapter, known = file.known)
        }
        val target = Place(folders.ref(source, title), dir.uri.toString())
        val _ = moves.move(
            from,
            target,
            moving,
            keep = false,
            reserved = emptyList(),
            SeriesRef(manga.source, manga.url),
        )
        folders.refresh(provider.findMangaDir(manga.sourceTitle, source) to manga, dir to renamed)
        folders.removeIfEmpty(from.ref)
    }

    /** As [renamingSeries], for a source folder [from] renamed to [to]: every series folder in it first. */
    internal suspend fun renamingSource(from: String, to: String, block: suspend () -> Unit) {
        val inSource = moves.openJournals().flatMap { listOf(it.origin, it.target) }
            .filter { it.source.equals(from, ignoreCase = true) }
        val others = inSource.flatMap { ref -> moves.partners(listOf(ref)) }
            .filterNot { it.source.equals(from, ignoreCase = true) }
        val keys = listOf(FolderKey(from, null), FolderKey(to, null)) + others.map(::key)
        locks.withFolders(keys) {
            sourceFolder(from)?.let { uri -> walkLeftovers(fs, uri, { FolderRef(from, it) }) { recover(it) } }
            val (old, new) = listOf(from, to).map { DownloadIndex.folderKey(it, "") }
            // Onto one that is there it isn't renamed
            val isRenaming = sourceFolder(from) != null && sourceFolder(to) == null
            provider.neiroIndex.renamingFolders(
                { key -> if (isRenaming && key.startsWith(old)) new + key.removePrefix(old) else null },
            ) {
                block()
                sourceFolder(to) != null
            }
            if (from != to) {
                moves.renamed { ref -> if (ref.source.equals(from, ignoreCase = true)) ref.copy(source = to) else ref }
            }
        }
    }

    /**
     * In the background once per process after the app starts: settles every open journal, then, until one walk of the
     * downloads folder and Local source's read all of them and left nothing ([walked]), the leftovers in every series
     * folder: a move of ours is always in the index, so only 0.21.3.36's and those of a lost index are found that way.
     * Each folder is worked on under its lock. A download folder left empty is removed, and its source folder after it when that is
     * left empty too, unless the download queue may write there ([StoredFolders.isQueued]). Moves wait for it to end.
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
            guarded(Unit) { chapterFiles.goOnLooking() }
        }
    }

    private suspend fun sweep() {
        // Open journals first, each with both its folders, wherever they are
        moves.openJournals().forEach { entry ->
            withFolders(listOf(entry.origin, entry.target)) {
                val places = listOfNotNull(folders.place(entry.origin), folders.place(entry.target)).toTypedArray()
                recoverIndexed(entry, *places)
            }
        }
        val root = location.root()?.uri?.toString()
        val localRoot = storageManager.getLocalSourceDirectory()?.uri?.toString()
        val roots = "$root\n$localRoot"
        if (walked.get() == roots) return
        val sources = root?.let { (fs.list(it) as? Listing.Listed)?.nodes }.orEmpty()
            .filter { it.isDirectory && !it.name.startsWith(PREFIX) }
        var whole = sources.isNotEmpty() && localRoot != null
        sources.forEach { sourceDir ->
            var removed = false
            val uri = root?.let { fs.child(it, sourceDir.name) }
            val clean = uri != null && walkLeftovers(fs, uri, { FolderRef(sourceDir.name, it) }) { place ->
                withFolders(listOf(place.ref)) {
                    recover(place)
                    if (!folders.isQueued(place.ref.source, place.ref.series) &&
                        folders.removeIfEmptyFolder(place.uri)
                    ) {
                        removed = true
                        logcat(LogPriority.INFO) { "Removed the emptied folder ${place.ref.series}" }
                    }
                }
            }
            whole = whole && clean
            if (removed && uri != null) {
                locks.withFolders(listOf(FolderKey(sourceDir.name, null))) {
                    if (!folders.isQueued(sourceDir.name, null)) {
                        val _ = folders.removeIfEmptyFolder(uri)
                    }
                }
            }
        }
        // Local source's folders: To Local's journals and what 0.21.3.36 left there (moves to Local), never removed
        if (localRoot != null) {
            val clean = walkLeftovers(fs, localRoot, FolderRef::local) { place ->
                withFolders(listOf(place.ref)) { recover(place) }
            }
            whole = whole && clean
        }
        if (whole) walked.set(roots)
    }

    /** The uri of the source folder [source]; null when it isn't there or can't be read. */
    private fun sourceFolder(source: String): String? {
        val root = location.root()?.uri?.toString() ?: return null
        return (fs.list(root) as? Listing.Listed)?.nodes
            ?.firstOrNull { it.isDirectory && it.name.equals(source, ignoreCase = true) }
            ?.let { fs.child(root, it.name) }
    }

    /**
     * Before a recovery of [refs]: an open journal whose folder is gone leaves the index then, and only a walk finds it
     * if the folder was moved elsewhere.
     */
    private suspend fun walkAgainIfGone(refs: Collection<FolderRef>) {
        val gone = moves.openJournals()
            .any { (it.target in refs || it.origin in refs) && fs.folder(it.target) == FolderAt.Missing }
        if (gone) walked.delete()
    }

    /** Settles the open journal [entry], its folders at [places] (one may be missing), and removes those left empty. */
    private suspend fun recoverIndexed(entry: OpenJournal, vararg places: Place) {
        var touched = false
        walkAgainIfGone(listOf(entry.origin, entry.target))
        places.forEach { recovering[it.uri] = it.ref }
        try {
            moves.recover(places.toList(), listOf(entry.origin, entry.target)) { touched = true }
        } finally {
            places.forEach { recovering.remove(it.uri) }
        }
        // As the move does at its end. The cache follows by itself, as its removal would wait for the sources
        listOf(entry.origin, entry.target).filter(folders::removeSeriesIfEmpty).forEach {
            val _ = folders.removeSourceIfEmpty(it.source)
        }
        if (touched) downloadCache.invalidateCache()
    }

    /** Cancels the queued downloads of the chapters [ids], which get another file now. */
    internal suspend fun cancelQueued(ids: Set<Long>) = cancelQueued { it.chapter.id in ids }

    private suspend fun cancelQueued(isGoing: (Download) -> Boolean) {
        downloadManager.queueState.value.filter(isGoing)
            .takeIf { it.isNotEmpty() }
            ?.let { downloadManager.cancelQueuedDownloads(it) }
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
