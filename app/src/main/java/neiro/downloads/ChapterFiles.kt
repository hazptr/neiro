package neiro.downloads

import com.hippo.unifile.UniFile
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.download.DownloadCache
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.source.Source
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import neiro.data.db.NeiroDb
import neiro.details.sourceTitle
import neiro.library.SeriesKey
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.chapter.repository.ChapterRepository
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import java.util.concurrent.atomic.AtomicInteger

@BindingContainer
@ContributesTo(AppScope::class)
object DownloadIndexBindings {

    @Provides
    @SingleIn(AppScope::class)
    fun providesDownloadIndex(db: NeiroDb): DownloadIndex = DownloadIndex(db)
}

/** The key of [manga]'s download folder in the [DownloadIndex]. */
internal fun DownloadProvider.folderKey(manga: Manga, source: Source): String =
    DownloadIndex.folderKey(getSourceDirName(source), getMangaDirName(manga.sourceTitle))

/** As [DownloadProvider.folderKey], of this one. */
internal val FolderRef.key: String get() = DownloadIndex.folderKey(source, series)

/** As [DownloadProvider.folderKey], of the folder [series] in the source's folder [source]. */
internal fun folderKey(source: UniFile?, series: String?): String =
    DownloadIndex.folderKey(source?.name.orEmpty(), series.orEmpty())

internal fun Manga.address(chapter: Chapter) = ChapterAddress(source, url, chapter.url)

/**
 * The files of a chapter among [stored], what the download cache has of the folder [folder]: by the index, and by Mihon's
 * names those nothing is known of. [series] is the address of its series, null when the caller doesn't know: then the
 * folder's series of [source] with a file for a chapter at [url].
 */
internal fun DownloadProvider.filesOf(
    name: String,
    scanlator: String?,
    url: String,
    source: Long,
    series: String?,
    folder: String?,
    stored: Set<String>,
): Set<String> {
    val files = neiroIndex.folder(folder.orEmpty())
    val all = series?.let(::listOf) ?: files.series.filter { it.source == source }.map { it.url }.ifEmpty { listOf("") }
    return all.flatMapTo(HashSet()) {
        files.of(ChapterAddress(source, it, url), stored) { getValidChapterDirNames(name, scanlator, url) }
    }
}

internal fun DownloadProvider.filesOf(
    chapter: Chapter,
    source: Long,
    series: String,
    folder: String?,
    stored: Set<String>,
) = filesOf(chapter.name, chapter.scanlator, chapter.url, source, series, folder, stored)

/**
 * The names by which one file of a chapter of [manga] is looked up on the storage: its files by the index, then those by
 * its name that nothing is known of.
 */
internal suspend fun namesOf(
    provider: DownloadProvider,
    manga: Manga,
    source: Source,
    name: String,
    scanlator: String?,
    url: String,
): Sequence<String> {
    val index = provider.neiroIndex.also { it.load() }
    val files = index.folder(provider.folderKey(manga, source))
    val byName = provider.getValidChapterDirNames(name, scanlator, url).asSequence().filter(files::isOpen)
    return files.of(ChapterAddress(manga.source, manga.url, url)).asSequence().flatMap { listOf(it, "$it.cbz") } +
        byName
}

/**
 * Whose the files in the download folders are, for the [DownloadIndex]: it tells the rules there which chapters a folder
 * may hold, and by which names.
 *
 * A folder may hold what the series of its title have at the sources of its name. Where some of them are in the library,
 * the others don't count: having looked at a series while browsing would make files of the one the user has unclear.
 */
@Inject
@SingleIn(AppScope::class)
class ChapterFiles(
    private val provider: DownloadProvider,
    private val cache: DownloadCache,
    private val sourceManager: SourceManager,
    private val chapterRepository: ChapterRepository,
    private val kept: KeptChapters,
    private val db: NeiroDb,
    preferenceStore: PreferenceStore,
) {
    private val index get() = provider.neiroIndex

    /** Whether every folder was looked at once. */
    private val isLookedAt = preferenceStore.getBoolean(Preference.appStateKey("neiro_downloads_looked_at"), false)

    /** Whether the user said that the downloads folder, which lists as empty, is ([reindex]). */
    private val isEmptied = preferenceStore.getBoolean(Preference.appStateKey("neiro_downloads_emptied"), false)

    /** Whether the user asked for the rebuild that comes next. */
    @Volatile
    private var isAsked = false

    /** Held while [lookAtAll] runs. */
    private val looking = Mutex()

    /** Moves with every change of a series or chapter. */
    private val changes = AtomicInteger()

    /** The folder asked for last, for the many chapters one refresh renames. */
    @Volatile
    private var last: Folder? = null

    init {
        val _ = db.onMihonChange("manga", "chapter") { changes.incrementAndGet() }
    }

    /** A series that may have files in a folder. */
    private class Owner(val id: Long, val key: SeriesKey)

    /** The [chapters] a folder may hold, as of [at], a count of [changes]; [id] is the series it was asked for. */
    private class Folder(val key: String, val id: Long, val at: Int, val chapters: Map<SeriesKey, List<Chapter>>) {
        private val byStart = HashMap<String, MutableList<Pair<SeriesKey, Chapter>>>().also { byStart ->
            val groups = HashMap<List<String>, String>()
            chapters.forEach { (key, all) ->
                all.forEach { chapter ->
                    // What all names of its file begin with: they are cut later, and spell other signs in many ways
                    val start = groups.getOrPut(chapter.scanlators) { chapter.scanlator.orEmpty().start } +
                        chapter.name.ifBlank { "Chapter" }.start
                    byStart.getOrPut(start.take(START)) { ArrayList(1) } += key to chapter
                }
            }
        }

        /** The chapters whose files may be called [name], and few others: all names of all would take long. */
        fun near(name: String): List<Pair<SeriesKey, Chapter>> {
            val start = name.start
            return (0..start.length).flatMap { byStart[start.take(it)].orEmpty() }
        }

        /** As [near], for a [name] without a chapter's hash. */
        fun nearPlain(name: String): List<Pair<SeriesKey, Chapter>> = byStart[name.start].orEmpty()

        private val String.start: String get() = buildString {
            for (c in this@start) {
                if (length >= START) break
                when (c) {
                    in 'a'..'z', in '0'..'9' -> append(c)
                    in 'A'..'Z' -> append(c.lowercaseChar())
                    else -> if (c.code >= 128) append(c.toString().toByteArray().toHexString())
                }
            }
        }.take(START)
    }

    private suspend fun keyOf(manga: Manga) = provider.folderKey(manga, sourceManager.getOrStub(manga.source))

    private suspend fun folder(manga: Manga): Folder {
        val key = keyOf(manga)
        val at = changes.get()
        last?.takeIf { it.key == key && it.id == manga.id && it.at == at }?.let { return it }
        return folder(key, manga.id, at, ownersOf(setOf(key), manga).getValue(key)).also { last = it }
    }

    private suspend fun folder(key: String, id: Long, at: Int, owners: List<Owner>) =
        Folder(key, id, at, owners.associate { it.key to chapterRepository.getChapterByMangaId(it.id) })

    /** The entries of [manga]'s folder, after a look at the files the download cache has there. */
    suspend fun of(manga: Manga): FolderFiles =
        look(manga, cache.chapterDirNames(manga.sourceTitle, manga.source).orEmpty())

    /** As [of], [names] being the files there. */
    suspend fun look(manga: Manga, names: Set<String>): FolderFiles {
        index.load()
        val key = keyOf(manga)
        val open = names.filter(index.folder(key)::isOpen)
        if (open.isNotEmpty()) {
            // One only looked at doesn't make the library's files unclear
            val library = if (manga.favorite) null else ownersOf(setOf(key), isLibrary = true).getValue(key)
            if (library.isNullOrEmpty()) {
                look(open, folder(manga))
            } else {
                look(open, folder(key, 0, 0, library), folder(manga))
            }
        }
        findSeries(setOf(key), manga)
        return index.folder(key)
    }

    /**
     * Finds out of which series the files in [folders], all of them after a start, may be that are unclear without it: an
     * older version or a backup wrote them. Every series of the folder counts, only looked at or not, and one with files
     * there under another title by now. What the name fits today doesn't, as chapters were renamed and dropped since: with a
     * series too few a delete would take its file.
     */
    suspend fun findSeries(folders: Set<String>? = null, manga: Manga? = null) {
        val unknown = (folders ?: index.folders()).associateWith { index.folder(it).unknown }
            .filterValues { it.isNotEmpty() }
        if (unknown.isEmpty()) return
        val owners = ownersOf(unknown.keys, manga, isBrowsed = true)
        db.transaction {
            unknown.forEach { (key, files) ->
                val all = owners.getValue(key).mapTo(HashSet()) { it.key } + index.folder(key).series
                index.fill(key, files.map { it.copy(mayBe = all) })
            }
        }
    }

    /**
     * As [of], [names] being the files of the folder [key], before a series leaves it or comes to it: also tells those of
     * the series outside the library where some are in it ([DownloadIndex.whose]).
     */
    suspend fun look(key: String, names: Set<String>) {
        index.load()
        findSeries(setOf(key))
        val open = names.filter(index.folder(key)::isOpen)
        if (open.isEmpty()) return
        val (library, all) = listOf(
            ownersOf(setOf(key), isLibrary = true),
            ownersOf(setOf(key), isBrowsed = true),
        ).map { folder(key, 0, 0, it.getValue(key)) }
        look(open, library, all)
    }

    /**
     * Whether the download cache says which files [manga] has: not while the downloads folder couldn't be listed. Where
     * files of it are known but its folder isn't there, only a listing that surely is one says that they are gone.
     *
     * Android also gives a picked folder it can't read as empty. One the user emptied still has the `.nomedia` the app put
     * there; without anything in it, it is only taken for empty once the user has said so ([reindex]). The source's folder
     * may be there too, and the source not have been known when it was listed.
     */
    suspend fun isListed(manga: Manga): Boolean {
        if (!cache.rootListed) return false
        if (cache.chapterDirNames(manga.sourceTitle, manga.source) != null || !hasKnown(manga)) return true
        val names = cache.rootNames
        if (names.isEmpty()) return isEmptied.get()
        val source = provider.getSourceDirName(sourceManager.getOrStub(manga.source))
        return manga.source in cache.folders() || names.none { it.equals(source, ignoreCase = true) }
    }

    /** Whether files of [manga] are known in its folder, there now or not. */
    suspend fun hasKnown(manga: Manga): Boolean {
        index.load()
        return SeriesKey.of(manga) in index.folder(keyOf(manga)).series
    }

    /** The user's "Reindex downloads": also takes a folder that lists as empty for one, until something is in it again. */
    fun reindex() {
        isAsked = true
        cache.invalidateCache()
    }

    /** The download cache was built again. */
    internal fun onRebuilt() {
        if (cache.rootNames.isNotEmpty()) {
            isEmptied.set(false)
        } else if (isAsked && cache.rootListed) {
            isEmptied.set(true)
        }
        isAsked = false
    }

    /** The files of a chapter of [manga] among [names], what its folder has, after a look at them. */
    suspend fun filesOf(manga: Manga, names: Set<String>): (Chapter) -> Set<String> {
        val files = look(manga, names)
        return { files.of(manga.address(it), names) }
    }

    /** The one of [chapters], [manga]'s, that each of [names], what its folder has, is; without those that are none's. */
    suspend fun chapterOf(manga: Manga, chapters: List<Chapter>, names: Collection<String>): Map<String, Chapter> {
        val filesOf = filesOf(manga, names.toSet())
        return chapters.sortedBy {
            it.sourceOrder
        }.flatMap { chapter -> filesOf(chapter).map { it to chapter } }.toMap()
    }

    /**
     * Looks at the files of the download cache that never were; whether there were any. One stopped on the way goes on
     * from there the next time, as each folder is written by itself.
     */
    suspend fun lookAtAll(): Boolean = looking.withLock {
        index.load()
        val folders = HashMap<String, List<String>>()
        cache.folders().forEach { (id, series) ->
            val source = provider.getSourceDirName(sourceManager.getOrStub(id))
            series.forEach { (name, files) ->
                val key = DownloadIndex.folderKey(source, name)
                val known = index.folder(key)
                files.filter(known::isNew).takeIf { it.isNotEmpty() }?.let { folders[key] = it }
            }
        }
        val owners = ownersOf(folders.keys)
        folders.forEach { (key, names) -> look(names, folder(key, 0, 0, owners[key].orEmpty())) }
        if (cache.rootListed) isLookedAt.set(true)
        folders.isNotEmpty()
    }

    /**
     * Builds the download cache again unless every folder was looked at once, which comes with it: in the background,
     * after a start. What the cache kept from before doesn't know the folders' keys.
     */
    suspend fun goOnLooking() {
        if (isLookedAt.get()) return
        cache.awaitIndex()
        looking.withLock { }
        // The one on disk is still good for a start before this one is through
        if (!isLookedAt.get()) cache.invalidateCache(deleteDiskCache = false)
    }

    /** Gives the files [names] of [folder] that nothing is known of to the chapters they fit, there or else in [all]. */
    private suspend fun look(names: List<String>, folder: Folder, all: Folder? = null) {
        val files = index.folder(folder.key)
        val names = names.map { it.withoutCbz }.distinctBy { it.lowercase() }
        val first = fits(names, folder)
        val then = all?.let { fits(names, it) }.orEmpty()
        val entries = names.map { DownloadIndex.whose(it, first.getValue(it), then[it].orEmpty()).after(files[it]) }
        index.fill(folder.key, entries.filter { files[it.name] != it })
    }

    /** The chapters of [folder] each of [names] fits, those of rows not on the source, hidden ones too, by [KeptFiles]. */
    private suspend fun fits(names: List<String>, folder: Folder): Map<String, Set<ChapterAddress>> {
        val files = index.folder(folder.key)
        val near = names.flatMapTo(LinkedHashSet(), folder::near).groupBy({ it.first }, { it.second })
        val found = HashMap<String, ChapterAddress>()
        val candidates = folder.chapters.flatMap { (key, chapters) ->
            val records = kept.of(key)
            val listed = near[key].orEmpty().filter { records[it.url]?.hidden != null || it.url !in records }
            if (records.isNotEmpty()) {
                val urls = chapters.mapTo(HashSet()) { it.url }
                val rows = chapters.associateWith { records[it.url] }.filterValues { it != null && it.hidden == null }
                // A pending one takes a file as a row dropped just now does
                val hidden = records.filterKeys { it !in urls }.mapNotNull { (url, row) ->
                    row.hidden?.let { it.chapter(0, url).copy(id = Long.MAX_VALUE) to row.takeUnless { it.pending } }
                }
                val free = listed.filter { files.of(key.address(it)).isEmpty() }
                val stored = nameLookup(names)
                KeptFiles(free, rows + hidden, provider) { stored(it.withoutCbz) }.files
                    .forEach { (row, file) -> found[file] = key.address(row) }
            }
            listed.map { candidate(key, it) }
        }
        val matches = DownloadIndex.match(names, candidates)
        // One of a row not on the source may be another series' too
        return names.associateWith { name ->
            val fits = matches.getValue(name)
            found[name]?.let { row -> fits.filterTo(hashSetOf(row)) { it.of != row.of } } ?: fits
        }
    }

    /** The chapters the file [name] of [manga]'s folder may be, by its name. */
    suspend fun near(manga: Manga, name: String): Set<ChapterAddress> = match(name, folder(manga))

    private fun match(name: String, folder: Folder): Set<ChapterAddress> {
        val near = folder.near(name)
        // Mostly it has the name its chapter gets now, and all names one may have take long
        near.singleOrNull()
            ?.takeIf { (_, it) -> provider.getChapterDirName(it.name, it.scanlator, it.url) == name }
            ?.let { (key, chapter) -> return setOf(key.address(chapter)) }
        return DownloadIndex.match(listOf(name), near.map { (key, it) -> candidate(key, it) }).getValue(name)
    }

    /**
     * Of the files of [backups], made from [mangas], those a look at their names wouldn't give to their chapters: what the
     * app or the user said against the name, or left unclear.
     */
    suspend fun exceptions(mangas: List<Manga>, backups: List<BackupManga>): List<List<BackupFile>> {
        index.load()
        val keys = mangas.map { keyOf(it) }
        val owners = ownersOf(keys.filterTo(HashSet()) { index.folder(it).all.isNotEmpty() }, isLibrary = true)
        // Reading a number takes long
        val blank = Chapter.create().copy(number = null)
        return mangas.indices.map { i ->
            val series = SeriesKey.of(mangas[i])
            val files = index.folder(keys[i]).all
                .filter { it.known != Known.NOBODY && (series in it.series || it in index.folder(keys[i]).unknown) }
            if (files.isEmpty()) return@map emptyList()
            val isShared = owners[keys[i]].orEmpty().any { it.key != series }
            val chapters = backups[i].chapters.map {
                val scanlators = it.scanlators.ifEmpty { listOfNotNull(it.scanlator) }
                blank.copy(url = it.url, name = it.name, scanlators = scanlators)
            }
            val folder = Folder(keys[i], 0, 0, mapOf(series to chapters))
            val rows = backups[i].neiroKeptChapters.mapTo(HashSet()) { it.url }
            files.filter { file ->
                isShared || file.known == Known.LEFT || file.series.size > 1 || file.chapter?.chapter in rows ||
                    match(file.name, folder).let {
                        if (file.chapter == null) it.size < 2 else it.singleOrNull() != file.chapter
                    }
            }.map { file ->
                val mayBe = file.mayBe.map { BackupSeries(it.source, it.url) }
                BackupFile(file.name, file.chapter?.chapter, file.known == Known.LEFT, mayBe)
            }
        }
    }

    /** Before some series are restored: those in the library, for [lookAgain]. */
    suspend fun beforeRestore(): Set<SeriesKey> {
        // By the series of now, as the ones it brings weren't there
        findSeries()
        return library()
    }

    /** After some series were restored, the library having been [before]: the looks before didn't know them. */
    suspend fun lookAgain(before: Set<SeriesKey>) = looking.withLock {
        index.lookAgain(before, library(), ::seriesOf)
    }

    private suspend fun library() =
        db.query("SELECT source_id, remote_url FROM manga WHERE user_favorite_at IS NOT NULL") {
            SeriesKey(getLong(0)!!, getString(1)!!)
        }.toSet()

    /** Says whose the [files] of [manga]'s folder are by a backup, unless that was said here ([DownloadIndex.fill]). */
    suspend fun restore(manga: Manga, files: List<BackupFile>) = index.fill(
        keyOf(manga),
        files.map { file ->
            val chapter = file.chapter?.let { ChapterAddress(manga.source, manga.url, it) }
            val mayBe = if (chapter == null) file.series.map { SeriesKey(it.source, it.url) } else emptyList()
            FileEntry(file.name, chapter, if (file.isLeft) Known.LEFT else Known.SAID, mayBe.toSet())
        },
        SeriesKey.of(manga),
    )

    /**
     * The files of those of [chapters] of [manga] that have some in its folder [dir], by a look at the storage; null when
     * it couldn't be listed.
     */
    suspend fun find(manga: Manga, chapters: List<Chapter>, dir: UniFile): Map<Chapter, List<UniFile>>? {
        val folder = SeriesFolder.of(dir) ?: return null
        val names = folder.names { chapters.flatMap(provider::validNames) }
        val filesOf = filesOf(manga, names)
        return chapters.associateWith { filesOf(it).mapNotNull(folder::find) }.filterValues { it.isNotEmpty() }
    }

    /** The ids of those of [chapters] of [manga] that have a download, by a look at the storage. */
    suspend fun stored(manga: Manga, source: Source, chapters: List<Chapter>): Set<Long> {
        val dir = provider.findMangaDir(manga.sourceTitle, source) ?: return emptySet()
        return find(manga, chapters, dir).orEmpty().keys.mapTo(HashSet()) { it.id }
    }

    /**
     * The name, without `.cbz`, that [download] gets in its series' folder. It is the chapter's in the index from now on, so
     * a download that ends with the app is known. One begun before keeps its name.
     */
    suspend fun expect(download: Download): String {
        val manga = download.manga
        val chapter = download.chapter
        val names = provider.validNames(chapter)
        of(manga).of(manga.address(chapter)).firstOrNull { it in names }?.let { return it }
        return namer(manga)(chapter, null).also {
            index.change(keyOf(manga), listOf(FileEntry(it, manga.address(chapter))))
        }
    }

    /**
     * Gives the name, without `.cbz`, for a new file of one of [manga]'s chapters, or for the file of the second, which it
     * was until now ([DownloadIndex.nameFor]); [entries]: those of its folder, if they were looked at.
     */
    suspend fun namer(manga: Manga, entries: FolderFiles? = null): (Chapter, was: Chapter?) -> String {
        val files = entries ?: of(manga)
        val folder = folder(manga)
        val series = SeriesKey.of(manga)
        return { chapter, was ->
            val name = provider.getChapterDirName(chapter.name, chapter.scanlator, chapter.url)
            val others = folder.nearPlain(name)
                .filterNot { (key, other) -> key == series && (other.url == chapter.url || other.url == was?.url) }
                .map { (key, other) -> candidate(key, other) }
            DownloadIndex.nameFor(name, candidate(series, chapter), others, files, was?.let { series.address(it) })
        }
    }

    /** The file [name] of [manga]'s folder is [chapter]'s. */
    suspend fun give(manga: Manga, name: String, chapter: Chapter, known: Known = Known.SAID) =
        index.change(keyOf(manga), listOf(FileEntry(name, manga.address(chapter), known)))

    /**
     * Of [names], the files now in the folder [key], those that may be deleted or moved for who wants [wanted]. Call holding
     * the folder's lock, and use it before that is given back: whose a file is changes.
     */
    internal suspend fun taken(key: String, names: Collection<String>, wanted: Wanted): Taken {
        index.load()
        // Files found for chapters have entries that say so, whoever else is in the folder
        val owners = if (wanted is Wanted.OfChapters) emptySet() else seriesOf(setOf(key)).getValue(key)
        return index.taken(key, names, wanted, owners)
    }

    /** Of [names], the files now in [manga]'s folder, those that come along as it gets another. As [taken]. */
    internal suspend fun leaving(manga: Manga, names: Collection<String>): Taken =
        taken(keyOf(manga), names, Wanted.Leaving(SeriesKey.of(manga), sharing(manga)))

    /** The series whose titles name each of [folders], by its key; also those only looked at. */
    suspend fun seriesOf(folders: Set<String>): Map<String, Set<SeriesKey>> =
        ownersOf(folders, isBrowsed = true).mapValues { (_, owners) -> owners.mapTo(HashSet()) { it.key } }

    /**
     * Before [manga] comes to the folder [key]: those of its files [names] that fit no chapter keep the series that are
     * there without it, so none becomes [manga]'s by a name it has too ([FileEntry.after]). Where nobody knows one that is
     * there, it is one without an address.
     */
    suspend fun keepFrom(manga: Manga, key: String, names: Set<String>) {
        val files = index.folder(key)
        val left = names.filter { files.isOpen(it) && files[it]?.mayBe.isNullOrEmpty() }.ifEmpty { return }
        val there = seriesOf(setOf(key)).getValue(key) + files.series - SeriesKey.of(manga)
        val mayBe = there.ifEmpty { setOf(SeriesKey(manga.source, "")) }
        index.fill(key, left.map { FileEntry(it.withoutCbz, null, Known.NOBODY, mayBe) })
    }

    /** The series an unclear file of [manga]'s folder may be of: those of the library, where some are. */
    suspend fun sharing(manga: Manga): Set<SeriesKey> = folder(manga).chapters.keys

    /** [manga] with the address it has now: what waited to be deleted while its series moved has the old one. */
    suspend fun current(manga: Manga): Manga =
        db.queryOne("SELECT source_id, remote_url FROM manga WHERE id = ?", manga.id) {
            manga.copy(source = getLong(0)!!, url = getString(1)!!)
        } ?: manga

    /**
     * The series each of the folders [keys] may hold files of, and [manga] in any case; [isLibrary]: only the library's,
     * [isBrowsed]: the others too where some are. One outside the library comes with the others there, as any of them may
     * have the files.
     */
    private suspend fun ownersOf(
        keys: Set<String>,
        manga: Manga? = null,
        isLibrary: Boolean = false,
        isBrowsed: Boolean = false,
    ): Map<String, List<Owner>> {
        if (keys.isEmpty()) return emptyMap()
        val names = db.query("SELECT DISTINCT source_id FROM manga") { getLong(0)!! }
            .associateWith { provider.getSourceDirName(sourceManager.getOrStub(it)) }
            .filterValues { name -> keys.any { it.startsWith("$name/", ignoreCase = true) } }
        suspend fun read(state: String) = db.query(
            "SELECT id, source_id, remote_url, remote_title FROM manga WHERE user_favorite_at $state " +
                "AND id IS NOT ? AND source_id IN (${names.keys.joinToString { "?" }})",
            manga?.id,
            *names.keys.toTypedArray(),
        ) {
            val source = getLong(1)!!
            DownloadIndex.folderKey(names.getValue(source), provider.getMangaDirName(getString(3)!!)) to
                Owner(getLong(0)!!, SeriesKey(source, getString(2)!!))
        }.filter { it.first in keys }.groupBy({ it.first }, { it.second })
        // By its title here, as after a rename its row has the new one already
        val own = manga?.let { mapOf(keyOf(it) to listOf(Owner(it.id, SeriesKey.of(it)))) }.orEmpty()
        val library = read("IS NOT NULL")
        val isEnough = isLibrary || (!isBrowsed && keys.all { it in library || (manga?.favorite == true && it in own) })
        val others = if (isEnough) emptyMap() else read("IS NULL")
        return keys.associateWith {
            val known = if (isBrowsed) library[it].orEmpty() + others[it].orEmpty() else library[it] ?: others[it]
            known.orEmpty() + own[it].orEmpty()
        }
    }

    private fun SeriesKey.address(chapter: Chapter) = ChapterAddress(source, url, chapter.url)

    /** [chapter] of the series [key] with the names its file may have, first the one it gets now. */
    private fun candidate(key: SeriesKey, chapter: Chapter): DownloadCandidate {
        val hash = provider.hash(chapter)
        val (own, shared) = provider.validNames(chapter).mapTo(LinkedHashSet()) { it.withoutCbz }
            .partition { it.endsWith(hash) }
        return DownloadCandidate(
            key.address(chapter),
            linkedSetOf(provider.ownFileName(chapter, cbz = false)) + own,
            shared,
        )
    }

    private companion object {
        /** How much of a name is compared by [Folder.near]. */
        const val START = 60
    }
}
