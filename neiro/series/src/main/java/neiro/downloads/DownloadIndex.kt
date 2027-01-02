package neiro.downloads

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import logcat.LogPriority
import neiro.data.db.NeiroDb
import neiro.data.db.NeiroTables
import neiro.library.SeriesKey
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.model.Manga
import java.util.concurrent.ConcurrentHashMap

/** A chapter as its source has it: the source, the address of the series there and its own. */
data class ChapterAddress(val source: Long, val series: String, val chapter: String) {
    val of: SeriesKey get() = SeriesKey(source, series)
}

/**
 * A chapter a file in a folder may be: [own], the names that only its address gives, and [shared], those another
 * chapter called the same may have too. Without `.cbz`.
 */
class DownloadCandidate(val chapter: ChapterAddress, val own: Collection<String>, val shared: Collection<String>)

/** How a file's [FileEntry] is known, in the table by its ordinal. */
enum class Known {
    /** Its name fitted that chapter alone, or several (it is unclear). */
    NAME,

    /** The app put it there, or the user or a backup said so. */
    SAID,

    /** The user leaves it unclear: not to be asked about again. */
    LEFT,

    /**
     * Its name fitted no chapter. As one without an entry it goes by its name, but isn't looked at with every rebuild unless
     * it has series it may be of: of any other it can't be for sure ([FileEntry.after]).
     */
    NOBODY,
}

/**
 * A file's [name] as it is written, without `.cbz`, and its [chapter], null when that is unclear: then [mayBe] has the
 * series it may be of, wherever their folders are by now. Without any there, that is still to be found out.
 */
data class FileEntry(
    val name: String,
    val chapter: ChapterAddress?,
    val known: Known = Known.SAID,
    val mayBe: Set<SeriesKey> = emptySet(),
) {
    val isUnclear: Boolean get() = chapter == null && known != Known.NOBODY

    /** The series it is of, or may be; none while nothing is known. */
    val series: Set<SeriesKey> get() = chapter?.let { setOf(it.of) } ?: mayBe

    /**
     * This, by a look, of a file that [was] known as of no chapter and may be of some series: it is for sure only of one of
     * those. Another that came to the folder since may have a chapter of that name by chance, and its delete would take it.
     */
    fun after(was: FileEntry?): FileEntry {
        val before = was?.takeIf { it.known == Known.NOBODY }?.mayBe.orEmpty()
        return when {
            before.isEmpty() -> this
            known == Known.NOBODY -> copy(mayBe = before)
            chapter == null || chapter.of in before -> this
            else -> copy(chapter = null, mayBe = before + chapter.of)
        }
    }
}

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

    /** The table can't be read: this run knows files by their names, and what it finds out is gone with it. */
    private var isBroken = false

    /** Reads the table, once. Until then no file has an entry. */
    suspend fun load() {
        if (isLoaded) return
        loading.withLock {
            if (isLoaded) return
            try {
                // Each row has its own copy of what others have too, most of all its series' address
                val texts = HashMap<String, String>()
                fun shared(text: String) = texts.getOrPut(text) { text }
                db.query("SELECT folder, name, known, source_id, url, chapter_url, may_be FROM neiro_download") {
                    val chapter = getLong(3)?.let { ChapterAddress(it, shared(getString(4)!!), getString(5)!!) }
                    val mayBe = getString(6)?.let(::seriesIn).orEmpty()
                    shared(getString(0)!!) to
                        FileEntry(shared(getString(1)!!), chapter, Known.entries[getLong(2)!!.toInt()], mayBe)
                }.groupBy({ it.first }, { it.second }).forEach { (folder, files) ->
                    folders[folder] = FolderFiles.NONE.with(emptyList(), files, isGuess = false)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e) { "Can't read whose the downloads are" }
                isBroken = true
            }
            isLoaded = true
        }
    }

    /** The entries of the folder [key] ([folderKey]). */
    fun folder(key: String): FolderFiles = folders[key] ?: FolderFiles.NONE

    /**
     * What [wanted] gets of [names], the files in [folder] ([folderKey]); [owners]: all series that may have files there, also
     * those only looked at.
     */
    fun taken(folder: String, names: Collection<String>, wanted: Wanted, owners: Set<SeriesKey>): Taken =
        folder(folder).taken(folder, names, wanted, owners)

    /** How many of [names], what is stored in [folder] ([folderKey]), are downloads of [manga], or may be. */
    fun count(folder: String?, names: Set<String>, manga: Manga): Int =
        folder(folder.orEmpty()).count(names, SeriesKey.of(manga))

    /** Forgets [remove] in [folder], and puts [put]: what is said, so before a file is written or renamed. */
    suspend fun change(
        folder: String,
        put: Collection<FileEntry> = emptyList(),
        remove: Collection<String> = emptyList(),
    ) = write(folder, put, remove, isGuess = false)

    /**
     * Puts [files] where nothing better is known yet: for a look at [folder], or a backup [of] a series. The series an
     * unclear one may be of only ever get more by it ([FileEntry.over]).
     */
    suspend fun fill(folder: String, files: Collection<FileEntry>, of: SeriesKey? = null) {
        load()
        db.transaction {
            write(folder, files.map { it.over(folder(folder)[it.name], of) }, emptyList(), isGuess = true)
        }
    }

    private suspend fun write(
        folder: String,
        put: Collection<FileEntry>,
        remove: Collection<String>,
        isGuess: Boolean,
    ) {
        load()
        if (put.isEmpty() && remove.isEmpty()) return
        db.transaction {
            if (!isBroken) {
                remove.chunked(500).forEach { names ->
                    db.execute(
                        "DELETE FROM neiro_download WHERE folder = ? AND key IN (${names.joinToString { "?" }})",
                        folder,
                        *names.map { it.key }.toTypedArray(),
                    )
                }
                put.forEach {
                    db.execute(
                        "INSERT INTO neiro_download VALUES (?, ?, ?, ?, ?, ?, ?, ?) ON CONFLICT(folder, key) " +
                            "DO UPDATE SET name = excluded.name, known = excluded.known, " +
                            "source_id = excluded.source_id, url = excluded.url, " +
                            "chapter_url = excluded.chapter_url, may_be = excluded.may_be" +
                            if (isGuess) {
                                " WHERE known IN (${it.known.fills.joinToString { known -> "${known.ordinal}" }}) " +
                                    "OR (known = excluded.known AND chapter_url IS NULL AND excluded.chapter_url IS NULL)"
                            } else {
                                ""
                            },
                        folder,
                        it.name.key,
                        it.name.withoutCbz,
                        it.known.ordinal.toLong(),
                        it.chapter?.source,
                        it.chapter?.series,
                        it.chapter?.chapter,
                        it.mayBe.takeIf { series -> series.isNotEmpty() }?.let(::textOf),
                    )
                }
            }
            db.afterCommit { update(folder) { it.with(remove, put, isGuess) } }
        }
    }

    private fun update(folder: String, change: (FolderFiles) -> FolderFiles) {
        val _ = folders.compute(folder) { _, files ->
            change(files ?: FolderFiles.NONE).takeUnless { it.all.isEmpty() }
        }
    }

    /** The folders with entries. */
    suspend fun folders(): Set<String> {
        load()
        return folders.keys.toSet()
    }

    /**
     * Has the files looked at again whose names told no chapter, or none of a series in the library [before] a backup brought
     * more to it, [now]. Not one that may be of a series that isn't among [here], those of its folder: the others there would
     * get it.
     */
    suspend fun lookAgain(
        before: Set<SeriesKey>,
        now: Set<SeriesKey>,
        here: suspend (Set<String>) -> Map<String, Set<SeriesKey>>,
    ) {
        val owners = here(folders())
        folders.forEach { (folder, files) ->
            val byName = files.all.filter { it.known == Known.NOBODY || it.known == Known.NAME }
            val again = byName.filter {
                it.series.isEmpty() ||
                    (
                        it.series.none(before::contains) && !now.containsAll(it.series) &&
                            owners[folder].orEmpty().containsAll(it.series)
                        )
            }
            // One keeps the series it may be of: the new look asks the library alone
            val kept = again.filter {
                it.chapter == null && it.mayBe.isNotEmpty()
            }.map { it.copy(known = Known.NOBODY) }
            change(folder, put = kept, remove = again.map { it.name })
        }
    }

    /**
     * Runs [rename], which says whether it renamed the folders [to] gives a new key for. The files are known in the new
     * ones before, for the app may end in between.
     */
    suspend fun renamingFolders(to: (String) -> String?, rename: suspend () -> Boolean) {
        load()
        val renames = folders.keys.mapNotNull { from -> to(from)?.takeIf { it != from }?.let { from to it } }
        db.transaction { renames.forEach { (from, new) -> change(new, folder(from).all) } }
        val isRenamed = rename()
        db.transaction {
            renames.forEach { (from, new) ->
                change(if (isRenamed) from else new, remove = folder(from).all.map { it.name })
            }
        }
    }

    /** Follows the series whose addresses [to] gives a new one for, wherever their files are. */
    suspend fun seriesMoved(to: Map<SeriesKey, SeriesKey>) = moved(to.keys) { file ->
        file.copy(
            chapter = file.chapter?.let { chapter ->
                to.getValue(chapter.of).let { ChapterAddress(it.source, it.url, chapter.chapter) }
            },
            mayBe = file.mayBe.mapTo(HashSet()) { to[it] ?: it },
        )
    }

    /** Follows the chapters of [series] whose urls [to] gives a new one for, wherever their files are. */
    suspend fun chaptersMoved(series: SeriesKey, to: Map<String, String>) {
        if (to.isEmpty()) return
        moved(setOf(series)) { file ->
            file.copy(chapter = file.chapter?.let { it.copy(chapter = to[it.chapter] ?: it.chapter) })
        }
    }

    private suspend fun moved(series: Set<SeriesKey>, to: (FileEntry) -> FileEntry) {
        load()
        db.transaction {
            folders.forEach { (folder, files) ->
                change(folder, files.all.filter { file -> file.series.any { it in series } }.map(to))
            }
        }
    }

    companion object {
        /** What a folder is known by: its source's name for one and its series' in it, in any case. */
        fun folderKey(source: String, series: String): String = "$source/$series".lowercase()

        /** The chapters each of [names] in one folder may be: those of [candidates] only it tells, else all called so. */
        fun match(names: Collection<String>, candidates: List<DownloadCandidate>): Map<String, Set<ChapterAddress>> {
            fun called(names: (DownloadCandidate) -> Collection<String>) = candidates
                .flatMap { candidate -> names(candidate).map { it.key to candidate.chapter } }
                .groupBy({ it.first }, { it.second }).mapValues { it.value.toSet() }
            val own = called { it.own }
            val shared = called { it.shared }
            return names.associateWith { own[it.key] ?: shared[it.key] ?: emptySet() }
        }

        /**
         * Whose the file [name] is, by the chapters it fits: of the series its folder is named for those of the [library],
         * else the [others]'. With several it is unclear, never one's by a guess, as a delete would take it.
         */
        fun whose(name: String, library: Set<ChapterAddress>, others: Set<ChapterAddress> = emptySet()): FileEntry {
            val chapters = library.ifEmpty { others }
            val mayBe = if (chapters.size > 1) chapters.mapTo(HashSet()) { it.of } else emptySet()
            return FileEntry(name, chapters.singleOrNull(), if (chapters.isEmpty()) Known.NOBODY else Known.NAME, mayBe)
        }

        /**
         * The name for a new file of [candidate], without `.cbz`: [name], or the one only its address gives when another
         * chapter could be meant by it, of [others] or of a file with an entry in [files], but one that was the same
         * chapter's until now ([was]).
         */
        fun nameFor(
            name: String,
            candidate: DownloadCandidate,
            others: List<DownloadCandidate>,
            files: FolderFiles,
            was: ChapterAddress? = null,
        ): String {
            fun isAnothers(name: String) =
                files[name]?.let { it.chapter == null || it.chapter !in setOf(candidate.chapter, was) } == true
            val isShared = name !in candidate.own &&
                match(listOf(name), others).getValue(name).any { it != candidate.chapter }
            if (!isShared && !isAnothers(name)) return name
            val own = candidate.own.first()
            // Another series' chapter may have the same url
            return generateSequence(1) { it + 1 }.map { if (it == 1) own else "$own ($it)" }.first { !isAnothers(it) }
        }
    }
}

/** The entries of one folder; it never changes. */
class FolderFiles private constructor(private val byKey: Map<String, FileEntry>) {

    val all: Collection<FileEntry> get() = byKey.values

    /** The series with files here. */
    val series: Set<SeriesKey> by lazy { all.mapNotNullTo(HashSet()) { it.chapter?.of } }

    private val byChapter by lazy { all.filter { it.chapter != null }.groupBy({ it.chapter!! }, { it.name }) }

    /** The unclear ones of which it is still to be found out whose they may be. */
    val unknown: List<FileEntry> by lazy { all.filter { it.isUnclear && it.mayBe.isEmpty() } }

    private val hasUnclear by lazy { all.any { it.isUnclear } }

    /** The last names asked for, by key: the same set comes again for each chapter of a list. */
    @Volatile
    private var stored = Stored(emptySet(), emptyMap(), emptySet())

    /** The entry of the file [name], null when it has none. */
    operator fun get(name: String): FileEntry? = byKey[name.key]

    /** Whether the file [name] goes by its name, as nothing is known of it. */
    fun isOpen(name: String): Boolean = name !in closed && this[name].let { it == null || it.known == Known.NOBODY }

    /** Whether the file [name] is still to be looked at, or again ([DownloadIndex.lookAgain]). */
    fun isNew(name: String): Boolean =
        this[name].let { it == null || (it.known == Known.NOBODY && it.mayBe.isNotEmpty()) }

    /** The names, as they are written, of those with an entry: most are asked for so. */
    private val closed by lazy { all.filter { it.known != Known.NOBODY }.mapTo(HashSet()) { it.name } }

    /** The files of [chapter], stored or not. */
    fun of(chapter: ChapterAddress): List<String> = byChapter[chapter].orEmpty()

    /** Of [names], what is stored here, the files of [chapter]; [byName] has the names of one nothing is known of. */
    fun of(chapter: ChapterAddress, names: Set<String>, byName: () -> List<String> = ::emptyList): Set<String> {
        // Mostly they are there as they are known, and not all names have to be compared in any case
        val known = of(chapter).flatMapTo(LinkedHashSet()) { name -> listOf(name, "$name.cbz").filter { it in names } }
        if (known.isNotEmpty()) return known
        val stored = stored(names)
        val own = of(chapter).flatMapTo(LinkedHashSet()) { stored.byKey[it.key].orEmpty() }
        if (stored.open.isNotEmpty()) {
            byName().map { it.key }.filter { it in stored.open }.flatMapTo(own) { stored.byKey.getValue(it) }
        }
        return own
    }

    /** How many of [names], what is stored here, are not known to be another series' than [key], or unclear. */
    fun count(names: Set<String>, key: SeriesKey): Int =
        if (!hasUnclear && series.all { it == key }) names.size else names.count { this[it].isOpenTo(key) }

    /** Whether a file with this entry is [key]'s, or nothing is known of it. */
    private fun FileEntry?.isOpenTo(key: SeriesKey) = this == null || (chapter?.let { it.of == key } ?: !isUnclear)

    /**
     * Whether the file [name] is surely [key]'s, so that what is done with all of a series may take it; [owners] are the
     * series the folder may have files of. One nothing is known of is only where no other may have files; that it may be
     * [key]'s is no proof then, only that it may be another's counts. With null, whether it is surely none of the [owners]'.
     */
    private fun isSurely(name: String, key: SeriesKey?, owners: Set<SeriesKey>): Boolean {
        val entry = this[name]
        val of = entry?.series.orEmpty()
        return when {
            entry == null || entry.known == Known.NOBODY -> key == null || (owners + series + of).all { it == key }
            of.isNotEmpty() -> if (key == null) of.none { it in owners } else of.all { it == key }
            key == null -> owners.isEmpty()
            else -> (owners + series).all { it == key }
        }
    }

    /**
     * Whether the file [name] comes along when [key] gets another folder: what is surely its own, and where no [others] may
     * have files also what may be.
     */
    private fun isComing(name: String, key: SeriesKey, others: Set<SeriesKey>): Boolean {
        val entry = this[name]
        val of = entry?.series.orEmpty()
        return when {
            others.isEmpty() -> of.isEmpty() || key in of
            entry?.known == Known.NOBODY -> false
            else -> of.isNotEmpty() && of.all { it == key }
        }
    }

    /** See [DownloadIndex.taken]. */
    internal fun taken(folder: String, names: Collection<String>, wanted: Wanted, owners: Set<SeriesKey>): Taken {
        val files = names.filter { isTaken(it, wanted, owners) }
        val others = when (wanted) {
            is Wanted.All -> wanted.series?.let { owners + series - it }
            is Wanted.Leaving -> wanted.sharing + series - wanted.series
            is Wanted.Picked, is Wanted.OfChapters -> null
        }
        return Taken(folder, files, isFolder = files.size == names.size && others?.isEmpty() == true)
    }

    private fun isTaken(name: String, wanted: Wanted, owners: Set<SeriesKey>): Boolean {
        val of = this[name]?.chapter?.of
        return when (wanted) {
            is Wanted.All -> {
                val isMeant = wanted.keys == null || name.key in wanted.keys || (of != null && of == wanted.series)
                isMeant && isSurely(name, wanted.series, owners)
            }

            is Wanted.Picked ->
                name.key in wanted.keys &&
                    if (wanted.series == null) isSurely(name, null, owners) else of == null || of == wanted.series

            is Wanted.OfChapters ->
                name.key in wanted.keys &&
                    (
                        of == wanted.series ||
                            (isOpen(name) && this[name]?.mayBe.orEmpty().let { it.isEmpty() || wanted.series in it })
                        )

            is Wanted.Leaving -> isComing(name, wanted.series, series + owners - wanted.series)
        }
    }

    private fun stored(names: Set<String>): Stored = stored.takeIf { it.names === names } ?: run {
        val byKey = names.groupBy { it.key }
        Stored(names, byKey, byKey.keys.filterTo(HashSet(), ::isOpen)).also { stored = it }
    }

    /** Without [remove], and with [put], where nothing better is known when that [isGuess]. */
    internal fun with(remove: Collection<String>, put: Collection<FileEntry>, isGuess: Boolean): FolderFiles {
        val files = LinkedHashMap(byKey)
        remove.forEach { files.remove(it.key) }
        put.forEach {
            val name = it.name.withoutCbz
            val key = name.lowercase()
            val was = files[key]
            val isFilled =
                was == null || was.known in it.known.fills || (was.known == it.known && was.isUnclear && it.isUnclear)
            if (!isGuess || isFilled) files[key] = it.copy(name = name)
        }
        return FolderFiles(files)
    }

    private class Stored(val names: Set<String>, val byKey: Map<String, List<String>>, val open: Set<String>)

    companion object {
        val NONE = FolderFiles(emptyMap())
    }
}

/** What a look or a backup may put this over. A look's guess stays when another, begun before it, ends after it. */
private val Known.fills: Set<Known>
    get() = if (this == Known.SAID || this == Known.LEFT) {
        setOf(Known.NOBODY, Known.NAME)
    } else {
        setOf(Known.NOBODY)
    }

/**
 * This, by a look or a backup [of] a series, over what [was] known: when both are unclear with what outranks the other, and
 * with the series of both. Without any it stays to be found out: that [of] may have it doesn't say who else may.
 */
private fun FileEntry.over(was: FileEntry?, of: SeriesKey?): FileEntry {
    if (!isUnclear) return this
    val series = was?.series.orEmpty() + mayBe
    return copy(
        known = was?.takeIf { it.isUnclear && it.known !in known.fills }?.known ?: known,
        mayBe = if (series.isEmpty()) series else series + setOfNotNull(of),
    )
}

/** [series] as the table has them. */
private fun textOf(series: Set<SeriesKey>): String = Json.encodeToString(series.map { "${it.source} ${it.url}" })

private fun seriesIn(text: String): Set<SeriesKey> = Json.decodeFromString<List<String>>(text)
    .mapTo(HashSet()) { SeriesKey(it.substringBefore(' ').toLong(), it.substringAfter(' ')) }

/** Names compare as shared storage does: case ignored, and a folder `X` and an archive `X.cbz` are one chapter. */
internal val String.key: String get() = withoutCbz.lowercase()

/** [this] without a `.cbz` extension, as the download index names an archive. */
val String.withoutCbz: String get() = if (endsWith(".cbz", ignoreCase = true)) dropLast(".cbz".length) else this
