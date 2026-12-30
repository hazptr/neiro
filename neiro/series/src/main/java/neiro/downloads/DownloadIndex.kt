package neiro.downloads

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import neiro.data.db.NeiroDb
import neiro.data.db.NeiroTables
import neiro.library.SeriesKey
import tachiyomi.domain.manga.model.Manga
import java.util.TreeMap
import java.util.concurrent.ConcurrentHashMap

/** A chapter as its source has it: the source, the address of the series there and its own. */
data class ChapterAddress(val source: Long, val series: String, val chapter: String)

/**
 * A chapter a file in a folder may be: [own], the names that only its address gives, and [shared], those another
 * chapter called the same may have too. Without `.cbz`.
 */
class DownloadCandidate(val chapter: ChapterAddress, val own: Collection<String>, val shared: Collection<String>)

/**
 * Which chapter is in which file, in [NeiroTables.Download]. The storage says which files there are, this whose they
 * are: a file is known by the address of its chapter, which stays the same when a row is deleted and comes back, and on
 * another phone.
 *
 * A folder is known by [folderKey], and a file in it by its name in any case and without `.cbz`, as Mihon's own index has
 * it. One without an entry is still to be looked at ([fill]) and goes by its name, as in Mihon. Where that fits several
 * chapters it is unclear, and stays nobody's: a guess would let a delete remove the wrong one. The entry of a file that
 * is gone stays, as storage that was taken out often reads as empty.
 *
 * Kept in memory too, once [load]ed: lists ask for every chapter they show.
 */
class DownloadIndex(private val db: NeiroDb) {

    private val folders = ConcurrentHashMap<String, FolderFiles>()
    private val loading = Mutex()

    @Volatile
    private var isLoaded = false

    /** Reads the table, once. Until then no file has an entry. */
    suspend fun load() {
        if (isLoaded) return
        loading.withLock {
            if (isLoaded) return
            db.query("SELECT folder, name, source_id, url, chapter_url FROM neiro_download") {
                val chapter = getLong(2)?.let { ChapterAddress(it, getString(3)!!, getString(4)!!) }
                getString(0)!! to FileEntry(getString(1)!!, chapter)
            }.groupBy({
                it.first
            }, { it.second }).forEach { (folder, files) -> folders[folder] = FolderFiles.of(files) }
            isLoaded = true
        }
    }

    /** The entries of the folder [key] ([folderKey]). */
    fun folder(key: String): FolderFiles = folders[key] ?: FolderFiles.NONE

    /** How many of [names], what is stored in the folder [key], aren't known to be another series' than [manga]. */
    fun count(key: String?, names: Set<String>, manga: Manga): Int =
        folder(key.orEmpty()).count(names, SeriesKey.of(manga))

    /** The keys of the folders with entries for files of [series], whichever it is in. */
    fun foldersOf(series: SeriesKey): Set<String> = folders.filterValues { series in it.series }.keys

    /**
     * Says whose files [put] names in [folder], by name, null for nobody's, and forgets [remove]. A download is said
     * before it is written: one killed at its end is known then.
     */
    suspend fun change(
        folder: String,
        put: Map<String, ChapterAddress?> = emptyMap(),
        remove: Collection<String> = emptyList(),
    ) = write(folder, remove = remove, put = put.map { (name, chapter) -> FileEntry(name.withoutCbz, chapter) })

    /** Says whose files [files] names in [folder] unless they have an entry, for a look at it or a backup. */
    suspend fun fill(folder: String, files: Map<String, ChapterAddress?>) {
        load()
        val known = folder(folder)
        write(
            folder,
            put = files.filterKeys {
                known[it] == null
            }.map { FileEntry(it.key.withoutCbz, it.value) },
            isNew = true,
        )
    }

    private suspend fun write(
        folder: String,
        remove: Collection<String> = emptyList(),
        put: List<FileEntry>,
        isNew: Boolean = false,
    ) {
        if (remove.isEmpty() && put.isEmpty()) return
        load()
        db.transaction {
            val known = folder(folder)
            // As it is written there, which may be in another case
            val gone = (remove + put.map { it.name }.takeUnless { isNew }.orEmpty()).mapNotNull { known[it]?.name }
            gone.forEach { db.execute("DELETE FROM neiro_download WHERE folder = ? AND name = ?", folder, it) }
            put.forEach {
                db.execute(
                    "INSERT OR ${if (isNew) "IGNORE" else "REPLACE"} INTO neiro_download VALUES (?, ?, ?, ?, ?)",
                    folder,
                    it.name,
                    it.chapter?.source,
                    it.chapter?.series,
                    it.chapter?.chapter,
                )
            }
            db.afterCommit { update(folder) { files -> files.with(remove, put, isNew) } }
        }
    }

    private fun update(folder: String, change: (FolderFiles) -> FolderFiles) {
        val _ = folders.compute(folder) { _, files -> change(files ?: FolderFiles.NONE).takeUnless { it.isEmpty } }
    }

    /**
     * Runs [rename], which says whether it renamed the folders [to] gives a new key for. The files are known in the new
     * ones before, for the app may end in between.
     */
    suspend fun renamingFolders(to: (String) -> String?, rename: suspend () -> Boolean) {
        load()
        val renames = folders.keys.mapNotNull { from -> to(from)?.takeIf { it != from }?.let { from to it } }
        db.transaction {
            renames.forEach { (from, new) -> change(new, put = folder(from).all.associate { it.name to it.chapter }) }
        }
        val isRenamed = rename()
        db.transaction {
            renames.forEach { (from, new) ->
                change(if (isRenamed) from else new, remove = folder(from).all.map { it.name })
            }
        }
    }

    /** Follows the series whose addresses [to] gives a new one for, wherever their files are. */
    suspend fun seriesMoved(to: Map<SeriesKey, SeriesKey>) = moved(to.keys) { chapter ->
        to.getValue(SeriesKey(chapter.source, chapter.series)).let {
            ChapterAddress(it.source, it.url, chapter.chapter)
        }
    }

    /** Follows the chapters of [series] whose urls [to] gives a new one for, wherever their files are. */
    suspend fun chaptersMoved(series: SeriesKey, to: Map<String, String>) = moved(setOf(series)) { chapter ->
        chapter.copy(chapter = to[chapter.chapter] ?: chapter.chapter)
    }

    private suspend fun moved(series: Set<SeriesKey>, to: (ChapterAddress) -> ChapterAddress) {
        load()
        db.transaction {
            series.flatMapTo(HashSet(), ::foldersOf).forEach { folder ->
                val files = folder(folder).all.mapNotNull { (name, chapter) ->
                    chapter?.takeIf { SeriesKey(it.source, it.series) in series }?.let { name to to(it) }
                        ?.takeIf { it.second != chapter }
                }
                change(folder, put = files.toMap())
            }
        }
    }

    companion object {
        /** What a folder is known by: its source's name for one and its series' in it, in any case. */
        fun folderKey(source: String, series: String): String = "$source/$series".lowercase()

        /** The chapters each of [names] in one folder may be: those of [candidates] only it tells, else all called so. */
        fun match(names: Collection<String>, candidates: List<DownloadCandidate>): Map<String, Set<ChapterAddress>> {
            val own = TreeMap<String, MutableSet<ChapterAddress>>(String.CASE_INSENSITIVE_ORDER)
            val shared = TreeMap<String, MutableSet<ChapterAddress>>(String.CASE_INSENSITIVE_ORDER)
            candidates.forEach { candidate ->
                candidate.own.forEach { own.getOrPut(it) { HashSet() }.add(candidate.chapter) }
                candidate.shared.forEach { shared.getOrPut(it) { HashSet() }.add(candidate.chapter) }
            }
            return names.associateWith { name -> name.withoutCbz.let { own[it] ?: shared[it] ?: emptySet() } }
        }

        /**
         * The name for a new file of [candidate], without `.cbz`: the plain one, or the one only its address gives when
         * another chapter could be meant by it, of [others] or of a file with an entry in [files], but one that was the
         * same chapter's until now ([was]).
         */
        fun nameFor(
            candidate: DownloadCandidate,
            others: List<DownloadCandidate>,
            files: FolderFiles,
            was: ChapterAddress? = null,
        ): String {
            val plain = candidate.shared.first()
            val taken = files[plain]
            val isAnothers = taken != null && taken.chapter.let { it == null || (it != candidate.chapter && it != was) }
            val isTaken = isAnothers ||
                match(listOf(plain), others).getValue(plain).any { it != candidate.chapter }
            return if (isTaken) candidate.own.first() else plain
        }
    }
}

/** A file's [name] as it is written, without `.cbz`, and its [chapter], null when that is unclear. */
data class FileEntry(val name: String, val chapter: ChapterAddress?)

/** The entries of one folder; it never changes. */
class FolderFiles private constructor(private val byKey: Map<String, FileEntry>) {

    val isEmpty: Boolean get() = byKey.isEmpty()

    val all: Collection<FileEntry> get() = byKey.values

    /** The series with files here. */
    val series: Set<SeriesKey> = byKey.values.mapNotNullTo(HashSet()) { file ->
        file.chapter?.let { SeriesKey(it.source, it.series) }
    }

    private val byChapter = byKey.values.filter { it.chapter != null }.groupBy { it.chapter!!.chapter }

    /** The last names asked for, by key: the same set comes again for each chapter of a list. */
    @Volatile
    private var stored = Stored(emptySet(), emptyMap(), emptySet())

    /** The entry of the file [name], null when it has none. */
    operator fun get(name: String): FileEntry? = byKey[name.key]

    /** The files of the chapter at [url], of the series [of] when given: another one in the folder may use the same. */
    fun of(url: String, of: SeriesKey? = null): List<String> =
        byChapter[url]?.map { it.name }?.filter { of == null || isOpenTo(it, of) }.orEmpty()

    /** Of [names], what is stored here, the files of the chapter at [url]: [byName] finds those without an entry. */
    fun of(url: String, names: Set<String>, byName: () -> List<String>): Set<String> {
        val stored = stored(names)
        val own = of(url).mapNotNullTo(LinkedHashSet()) { stored.byKey[it.key] }
        if (stored.unknown.isNotEmpty()) byName().filterTo(own) { it in stored.unknown }
        return own
    }

    /** Of [names], what is stored here, those without an entry. */
    fun unknown(names: Set<String>): Set<String> = stored(names).unknown

    /** How many of [names], what is stored here, are not known to be another series' than [key]. */
    fun count(names: Set<String>, key: SeriesKey): Int =
        if (series.all { it == key }) names.size else names.count { isOpenTo(it, key) }

    /** Whether the file [name] is [key]'s, or nobody's. */
    fun isOpenTo(name: String, key: SeriesKey): Boolean =
        this[name]?.chapter?.let { it.source == key.source && it.series == key.url } ?: true

    private fun stored(names: Set<String>): Stored = stored.takeIf { it.names === names }
        ?: if (isEmpty) {
            Stored(names, emptyMap(), names)
        } else {
            Stored(names, names.associateBy { it.key }, names.filterNotTo(HashSet()) { it.key in byKey })
        }.also { stored = it }

    /** Without [remove], and with [put], where nothing is yet when they are [isNew]. */
    internal fun with(remove: Collection<String>, put: Collection<FileEntry>, isNew: Boolean): FolderFiles {
        val files = LinkedHashMap(byKey)
        remove.forEach { files.remove(it.key) }
        put.forEach { if (isNew) files.putIfAbsent(it.name.key, it) else files[it.name.key] = it }
        return FolderFiles(files)
    }

    private class Stored(val names: Set<String>, val byKey: Map<String, String>, val unknown: Set<String>)

    companion object {
        val NONE = FolderFiles(emptyMap())

        internal fun of(files: List<FileEntry>) = NONE.with(emptyList(), files, isNew = false)
    }
}

/** Names compare as shared storage does: case ignored, and a folder `X` and an archive `X.cbz` are one chapter. */
private val String.key: String get() = withoutCbz.lowercase()

/** [this] without a `.cbz` extension, as the download index names an archive. */
val String.withoutCbz: String get() = if (endsWith(".cbz", ignoreCase = true)) dropLast(".cbz".length) else this
