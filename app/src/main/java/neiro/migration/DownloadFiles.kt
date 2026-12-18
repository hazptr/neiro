package neiro.migration

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import logcat.LogPriority
import mihon.core.metro.AppCoroutineScope
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.storage.service.StorageManager
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Names of files in flight, dot-prefixed so Local source and the moves skip them. What [DownloadFiles.recover] does
 * with each it finds:
 * - `.neiro-moving-<name>/`: a folder holding one file on its way into the folder around it (SAF can't rename on a
 *   move), with a [MovingNote] naming its origin folder and both its names. A copy whose source is still whole at the
 *   origin is deleted. Final name free: the file takes it. Taken: the file goes back to its origin under its own name.
 *   Neither: it is placed under a free name next to the final one. Nothing but a note in it: removed.
 * - `.neiro-replaced-<name>`: a copy set aside in place for an incoming one. `<name>` there again (exactly): deleted
 *   (the incoming copy is in). Absent: renamed back.
 * - `.neiro-moved-<name>`: a source already copied to its destination, renamed before its delete, with a
 *   `.neiro-movedto-<name>` [MovedNote] naming where the copy went. Copy there (or `<name>` back home): deleted. Else
 *   renamed back.
 * - `.neiro-copying-<name>` and `.neiro-<name>.copy` (main before these names): an unfinished copy, its source
 *   untouched: deleted.
 * - `.neiro-staged-<name>` (left by Keep new before these names): the chapter itself, renamed back, or to a free name.
 * - `.neiro-batch-<n>`: a [BatchNote] in the folder a batch of files moves into, each under its own name and then
 *   renamed. A listed file still here under its original name is finished like a file in a moving folder: it takes its
 *   final name when free, else goes back to the origin, else shows up under a free name. All settled: the note goes.
 */
internal sealed interface Leftover {
    data object Moving : Leftover
    data class Replaced(val name: String) : Leftover
    data class Moved(val name: String) : Leftover
    data class MovedNote(val name: String) : Leftover
    data object Copying : Leftover
    data class Staged(val name: String) : Leftover
    data object Batch : Leftover

    companion object {
        private val legacyCopy = Regex("""^\.neiro-.+\.copy( \(\d+\))?$""")

        fun of(fileName: String): Leftover? {
            fun rest(prefix: String) =
                fileName.takeIf { it.startsWith(prefix) }?.removePrefix(prefix)?.takeIf { it.isNotEmpty() }
            return when {
                fileName.startsWith(MOVING) -> Moving
                fileName.startsWith(BATCH) && fileName.length > BATCH.length -> Batch
                fileName.startsWith(COPYING) -> Copying
                else -> rest(REPLACED)?.let(::Replaced)
                    ?: rest(MOVED_NOTE)?.let(::MovedNote)
                    ?: rest(MOVED)?.let(::Moved)
                    ?: rest(STAGED)?.let(::Staged)
                    ?: Copying.takeIf { legacyCopy.matches(fileName) }
            }
        }
    }
}

private const val PREFIX = ".neiro-"
private const val MOVING = ".neiro-moving-"
private const val REPLACED = ".neiro-replaced-"
private const val MOVED = ".neiro-moved-"
private const val MOVED_NOTE = ".neiro-movedto-"
private const val COPYING = ".neiro-copying-"
private const val STAGED = ".neiro-staged-"
private const val BATCH = ".neiro-batch-"

/** The note in a moving folder. */
private const val NOTE = ".neiro-origin"

/** The device storage provider: its document ids are paths, so one name in a folder can be asked for directly. */
private const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"

/** How that provider's error for a missing document reads, behind whatever exception reaches the app. */
private const val MISSING_FILE = "java.io.FileNotFoundException: Missing file for "

private val noteJson = Json { ignoreUnknownKeys = true }

/** Where a file in a moving folder came from ([origin], a folder's uri, where it was [originalName]) and its [finalName]. */
@Serializable
internal data class MovingNote(val origin: String, val originalName: String, val finalName: String) {
    fun encode() = noteJson.encodeToString(serializer(), this)

    companion object {
        fun decode(text: String): MovingNote? = try {
            noteJson.decodeFromString(serializer(), text)
        } catch (e: Exception) {
            null
        }
    }
}

/**
 * A file of a batch: it leaves its origin as [originalName] and is then named [finalName]. [size] is a file's size when
 * it left (-1: a folder, or not known); a file of another size under [originalName] isn't this one.
 */
@Serializable
internal data class BatchEntry(val originalName: String, val finalName: String, val size: Long = -1)

/** The files of a batch moving from [origin] (a folder's uri) into the folder holding this note. */
@Serializable
internal data class BatchNote(val origin: String, val entries: List<BatchEntry>) {
    fun encode() = noteJson.encodeToString(serializer(), this)

    companion object {
        fun decode(text: String): BatchNote? = try {
            noteJson.decodeFromString(serializer(), text)
        } catch (e: Exception) {
            null
        }
    }
}

/**
 * Which of [entries] can move in one batch into a folder holding [taken] names, where the new entry's chapters may use
 * [reserved] names: while a batch is in flight, a listed original name in that folder must be one of its files, so no
 * original name may be there or be a chapter's, and no final name may be there, be another's original name or repeat.
 * Names compare ignoring case, as shared storage does. In order; one left out leaves the others as they are.
 */
internal fun batchable(
    entries: List<BatchEntry>,
    taken: Collection<String>,
    reserved: Collection<String>,
): List<Boolean> {
    fun key(name: String) = name.lowercase()
    val present = taken.mapTo(HashSet(), ::key)
    val chapters = reserved.mapTo(HashSet(), ::key)
    val originals = entries.mapTo(HashSet()) { key(it.originalName) }
    val finals = HashSet<String>()
    return entries.map { entry ->
        val original = key(entry.originalName)
        val final = key(entry.finalName)
        val ok = original != final &&
            !entry.originalName.startsWith(PREFIX) &&
            !entry.finalName.startsWith(PREFIX) &&
            original !in present &&
            original !in chapters &&
            final !in present &&
            final !in originals &&
            final !in finals
        if (ok) finals += final
        ok
    }
}

/** A folder's uri and a name in it. */
@Serializable
internal data class Place(val folder: String, val name: String)

/** Where the copy of a `.neiro-moved-` source went: any of [places] holding it means it arrived. */
@Serializable
internal data class MovedNote(val places: List<Place>) {
    fun encode() = noteJson.encodeToString(serializer(), this)

    companion object {
        fun decode(text: String): MovedNote? = try {
            noteJson.decodeFromString(serializer(), text)
        } catch (e: Exception) {
            null
        }
    }
}

internal enum class MovingStep { PLACE, RETURN, DROP, VISIBLE }

/**
 * What to try, in order, with a file found in a moving folder: [MovingStep.DROP] when it's a copy whose source is still
 * whole at its origin ([sourceWhole]), else place it when its final name is free, else (or when that fails) send it
 * back when its origin is there ([originFree] not null) with its own name free, and as the last resort place it under
 * a free name next to the final one ([MovingStep.VISIBLE]) so it never stays hidden.
 */
internal fun movingSteps(finalFree: Boolean, sourceWhole: Boolean, originFree: Boolean?): List<MovingStep> = when {
    sourceWhole -> listOf(MovingStep.DROP)
    else -> listOfNotNull(
        MovingStep.PLACE.takeIf { finalFree },
        MovingStep.RETURN.takeIf { originFree == true },
        MovingStep.VISIBLE,
    )
}

internal enum class LeftoverAction { DELETE, RESTORE, LEAVE }

/**
 * A copy set aside for an incoming one: deleted once a file has exactly its name ([exactPresent]), else renamed back.
 * Null (the folder couldn't be listed): left.
 */
internal fun asideAction(exactPresent: Boolean?): LeftoverAction = when (exactPresent) {
    true -> LeftoverAction.DELETE
    false -> LeftoverAction.RESTORE
    null -> LeftoverAction.LEAVE
}

/**
 * A source renamed before its delete after a copy: deleted once the copy is known to have [arrived], else renamed back
 * when its name is free ([nameFree]). Null: couldn't be told, left.
 */
internal fun movedAction(arrived: Boolean?, nameFree: Boolean?): LeftoverAction = when {
    arrived == true -> LeftoverAction.DELETE
    arrived == false && nameFree == true -> LeftoverAction.RESTORE
    else -> LeftoverAction.LEAVE
}

/** Whether a moving folder listed as [names] holds nothing but its note (null: couldn't be listed, so no). */
internal fun holderEmpty(names: List<String>?): Boolean = names != null && names.all { it == NOTE }

/** Files under a folder, all levels, and their total size; null when a listing failed or a size is unknown. */
internal data class Tally(val files: Int, val bytes: Long)

/** A copied folder is whole when both tallies are known, the source has files and both hold as many, as large. */
internal fun copyComplete(source: Tally?, copy: Tally?): Boolean =
    source != null && copy != null && source.files > 0 && source == copy

/**
 * The tally of a folder listed as [fileSizes] (-1: unknown) and [folders] (each one's own tally); null when a size or a
 * folder's tally is unknown. An empty file (a reader's `.nomedia`) counts like any other.
 */
internal fun tallyOf(fileSizes: List<Long>, folders: List<Tally?>): Tally? {
    if (fileSizes.any { it < 0 }) return null
    var files = fileSizes.size
    var bytes = fileSizes.sum()
    folders.forEach { inner ->
        if (inner == null) return null
        files += inner.files
        bytes += inner.bytes
    }
    return Tally(files, bytes)
}

/** Two file lengths are the same only when both are known and the same (0 counts as unknown). */
internal fun sameSize(a: Long, b: Long): Boolean = a > 0 && a == b

/**
 * Whether a file copied to [copied] bytes from [source] bytes looks whole: on its own by [sameSize]; inside a folder an
 * empty file is fine, as the folder's [Tally] against its source's decides.
 */
internal fun copiedSizeOk(copied: Long, source: Long, inFolder: Boolean): Boolean =
    if (inFolder) copied >= 0 && copied == source else sameSize(copied, source)

/**
 * Whether the folder at [uri] (a uri's string) is [folder] or inside it, by its uri. Only ever wrong towards "outside",
 * which costs a cache renewal.
 */
internal fun underFolder(uri: String, folder: String): Boolean =
    uri == folder || uri.startsWith("$folder/") || uri.startsWith("$folder%2F", ignoreCase = true)

/** A note read from a folder: [Found], [Missing] (absent or not a note) or [Unknown] (couldn't be read now). */
internal sealed interface NoteRead<out T> {
    data class Found<T>(val note: T) : NoteRead<T>
    data object Missing : NoteRead<Nothing>
    data object Unknown : NoteRead<Nothing>
}

/**
 * Whether [names] (a folder's listing) has a file other than [blockingName] (the one to be set aside) whose name equals
 * [name] ignoring case: on case-sensitive storage it would look like the incoming copy.
 */
internal fun caseClash(names: List<String>, name: String, blockingName: String?): Boolean =
    names.any { it.equals(name, ignoreCase = true) && it != blockingName }

/**
 * The names [chapter]'s download may have, each once, in the provider's order (its current name and the legacy one
 * are the same for many chapters).
 */
internal fun DownloadProvider.chapterFileNames(chapter: Chapter): List<String> =
    getValidChapterDirNames(chapter.name, chapter.scanlator, chapter.url).distinct()

/** File name to the ids of the chapters that may use it. */
internal fun DownloadProvider.fileOwners(chapters: List<Chapter>): Map<String, Set<Long>> {
    val owners = HashMap<String, MutableSet<Long>>()
    chapters.forEach { chapter ->
        chapterFileNames(chapter).forEach { owners.getOrPut(it) { HashSet() } += chapter.id }
    }
    return owners
}

/**
 * [chapter]'s files among [files], in the order of its valid names: the exact names if any is there, else names that
 * differ only in case, never a file whose exact name belongs to another chapter ([owners]: [fileOwners]).
 */
internal fun DownloadProvider.chapterFiles(
    chapter: Chapter,
    files: List<UniFile>,
    owners: Map<String, Set<Long>>,
): List<UniFile> {
    val byName = files.groupBy { it.name }
    return chapterNames(chapter, files.mapNotNull { it.name }, owners)
        .flatMap { byName[it].orEmpty() }
        .distinctBy { it.uri }
}

/** [chapterFiles] by name: [chapter]'s file names among [names]. */
internal fun DownloadProvider.chapterNames(
    chapter: Chapter,
    names: List<String>,
    owners: Map<String, Set<Long>>,
): List<String> {
    val valid = chapterFileNames(chapter)
    val exact = valid.filter { it in names }
    if (exact.isNotEmpty()) return exact
    return valid.flatMap { name ->
        names.filter { fileName ->
            fileName.equals(name, ignoreCase = true) && owners[fileName].orEmpty().all { it == chapter.id }
        }
    }.distinct()
}

/**
 * File moves for migrated downloads. Nothing here ever replaces an existing file: every step fails instead and
 * leaves the source file as it was, or leaves something [recover] puts right (see [Leftover]).
 *
 * Listings that decide a delete or a rename come from [entries], which tells a failed listing (null) from an empty
 * folder; UniFile's own listing reads both as empty.
 */
@Inject
@SingleIn(AppScope::class)
class DownloadFiles(
    private val context: Context,
    private val provider: DownloadProvider,
    private val downloadCache: DownloadCache,
    private val downloadManager: DownloadManager,
    private val storageManager: StorageManager,
    @AppCoroutineScope private val scope: CoroutineScope,
) {

    /** Held for all file work by migrations, so two never act on the same files. */
    private val lock = Mutex()

    private val swept = AtomicBoolean(false)

    /**
     * Runs [block] holding the file lock: the wait for it can be cancelled, the work can't. Once the work has run, its
     * result is returned even when the caller was cancelled meanwhile, so a caller can finish what must follow it.
     */
    internal suspend fun <T> withFileLock(block: suspend () -> T): T {
        lock.lock()
        var result: Result<T>? = null
        try {
            // Taking a free lock doesn't check for cancellation
            currentCoroutineContext().ensureActive()
            withContext(NonCancellable) { result = runCatching { block() } }
        } catch (e: CancellationException) {
            // Only the hand-back into a cancelled caller throws here; the work itself ran
            if (result == null) throw e
        } finally {
            lock.unlock()
        }
        return checkNotNull(result).getOrThrow()
    }

    internal class Entry(val name: String, val uri: Uri, val isDirectory: Boolean, val size: Long)

    /** The folder at [uri]'s entries, or null when they couldn't be listed. */
    private fun entries(uri: Uri): List<Entry>? {
        if (uri.scheme == "file") {
            val files = uri.path?.let { File(it).listFiles() } ?: return null
            return files.map {
                Entry(it.name, Uri.fromFile(it), it.isDirectory, if (it.isDirectory) -1 else it.length())
            }
        }
        return try {
            val childrenUri =
                DocumentsContract.buildChildDocumentsUriUsingTree(uri, DocumentsContract.getDocumentId(uri))
            val columns = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE,
            )
            context.contentResolver.query(childrenUri, columns, null, null, null)?.use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        // A row without a name can't be told apart from anything, so the listing isn't trusted
                        val name = cursor.getString(1) ?: return null
                        add(
                            Entry(
                                name = name,
                                uri = DocumentsContract.buildDocumentUriUsingTree(uri, cursor.getString(0)),
                                isDirectory = cursor.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR,
                                size = if (cursor.isNull(3)) -1L else cursor.getLong(3),
                            ),
                        )
                    }
                }
            }
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Couldn't list $uri" }
            null
        }
    }

    private fun entries(dir: UniFile): List<Entry>? = entries(dir.uri)

    /** The names in [dir], or null when it couldn't be listed. */
    internal fun names(dir: UniFile): List<String>? = entries(dir)?.map { it.name }

    /** Whether [dir] has a file named [name] ignoring case; null when it couldn't be listed. */
    private fun nameTaken(dir: UniFile, name: String): Boolean? =
        probe(dir, name) ?: names(dir)?.any { it.equals(name, ignoreCase = true) }

    /**
     * Whether [dir] has an entry named [name], asked of the provider for that one name instead of listing the folder,
     * which takes long on shared storage with hundreds of chapters. Answers like [nameTaken] does: the device's shared
     * storage ignores case. Null when it can't be asked that way (only the device storage provider names documents by
     * their path) or the answer isn't clear.
     */
    private fun probe(dir: UniFile, name: String): Boolean? {
        val uri = dir.uri
        if (uri.authority != EXTERNAL_STORAGE_AUTHORITY || name.isEmpty() || '/' in name) return null
        val childId = try {
            DocumentsContract.getDocumentId(uri) + "/" + name
        } catch (e: Exception) {
            return null
        }
        val child = DocumentsContract.buildDocumentUriUsingTree(uri, childId)
        return try {
            // No row isn't an answer the provider gives for a path: unclear
            context.contentResolver.query(
                child,
                arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID),
                null,
                null,
                null,
            )
                ?.use { it.moveToFirst() }
                ?.takeIf { it }
        } catch (e: Exception) {
            // Missing only when the provider says this one is; any other error is no answer, so the folder is listed
            if (e.message?.contains("$MISSING_FILE$childId at ") == true) false else null
        }
    }

    /** [dir] was listed and has no file named [name], ignoring case. */
    internal fun isFree(dir: UniFile, name: String): Boolean = nameTaken(dir, name) == false

    /** Whether [dir] has a file named exactly [name]; null when it couldn't be listed. */
    internal fun hasExact(dir: UniFile, name: String): Boolean? =
        if (probe(dir, name) == false) false else names(dir)?.any { it == name }

    private fun fileOf(entry: Entry): UniFile? = UniFile.fromUri(context, entry.uri)

    /** The file named exactly [name] in [dir]. */
    internal fun fileAt(dir: UniFile, name: String): UniFile? =
        if (probe(dir, name) == false) null else entries(dir)?.firstOrNull { it.name == name }?.let(::fileOf)

    /**
     * Moves [files] from [from] into [to], each renamed to its entry's final name there, two provider calls a file: a
     * [BatchNote] in [to] lists them first, so a batch cut short is finished by [recover]. Only on the device storage
     * provider with both folders on one volume, where a move is a rename; [to] is listed first and only the entries
     * [batchable] against it are tried, none while an unsettled note is there. Per file: true when it has its final name
     * in [to], false when it isn't there (back at the origin, or under a free name), null when it wasn't tried, so the
     * caller moves it another way.
     */
    internal fun moveBatch(from: UniFile, to: UniFile, files: List<Pair<UniFile, BatchEntry>>): List<Boolean?> {
        val results = MutableList<Boolean?>(files.size) { null }
        if (files.isEmpty() || !sameVolume(from.uri, to.uri)) return results
        // An unsettled note claims its original names in [to] until it is recovered
        val present = names(to) ?: return results
        if (present.any { Leftover.of(it) == Leftover.Batch }) return results
        val sizes = entries(from)?.associate { it.name to if (it.isDirectory) -1L else it.size } ?: return results
        val fits = batchable(files.map { it.second }, present, emptyList())
        val tried = files.indices.filter { fits[it] }.map { index ->
            val (file, entry) = files[index]
            Triple(index, file, entry.copy(size = sizes[entry.originalName] ?: -1L))
        }
        if (tried.isEmpty()) return results

        val note = BatchNote(from.uri.toString(), tried.map { it.third })
        val taken = present.mapTo(HashSet()) { it.lowercase() }
        val noteName = generateSequence(1) { it + 1 }.map { "$BATCH$it" }.first { it.lowercase() !in taken }
        val noteFile = writeNote(to, noteName, note.encode()) ?: return results
        if (readNote(to, noteName, BatchNote::decode) != NoteRead.Found(note)) {
            logcat(LogPriority.WARN) { "Couldn't read back $noteName in ${to.name}" }
            noteFile.delete()
            return results
        }
        var settled = true
        tried.forEach { (index, file, entry) ->
            val moved = moveBatchEntry(from, to, file, entry)
            if (moved == BatchMoved.UNSETTLED) settled = false
            results[index] = when (moved) {
                BatchMoved.UNTRIED -> null
                BatchMoved.PLACED -> true
                BatchMoved.NOT_PLACED, BatchMoved.UNSETTLED -> false
            }
        }
        if (settled) {
            noteFile.delete()
        } else {
            logcat(LogPriority.WARN) { "Left $noteName in ${to.name}: a file of it couldn't be settled" }
        }
        return results
    }

    private enum class BatchMoved { UNTRIED, PLACED, NOT_PLACED, UNSETTLED }

    /** Moves [file], one [entry] of a batch from [from] into [to] whose note is written, and names it. */
    private fun moveBatchEntry(from: UniFile, to: UniFile, file: UniFile, entry: BatchEntry): BatchMoved {
        val moved = try {
            DocumentsContract.moveDocument(context.contentResolver, file.uri, from.uri, to.uri)
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Couldn't move ${entry.originalName} directly" }
            null
        }
        if (moved == null) {
            // A provider can fail after the move itself: moved when it left [from] and is in [to]
            val left = hasExact(from, entry.originalName)?.not()
            val arrived = hasExact(to, entry.originalName)
            when {
                // Still home: nothing moved, and what is in [to] under that name is another file
                left == false -> return BatchMoved.UNTRIED
                // Gone from both, or where can't be told: the note stays for the recovery
                left == null || arrived != true -> return BatchMoved.UNSETTLED
            }
        } else if (renameDocument(moved, entry.finalName)) {
            return BatchMoved.PLACED
        }
        val done = settleBatchEntry(to, from, entry) ?: return BatchMoved.UNSETTLED
        // A file under the final name that this didn't name is another
        return if (done.placedAsFinal && !done.guessed) BatchMoved.PLACED else BatchMoved.NOT_PLACED
    }

    /** Both folders are on the device storage provider's same volume, where its move is a rename. */
    private fun sameVolume(a: Uri, b: Uri): Boolean = try {
        a.authority == EXTERNAL_STORAGE_AUTHORITY && b.authority == EXTERNAL_STORAGE_AUTHORITY &&
            DocumentsContract.getDocumentId(a).substringBefore(':') ==
            DocumentsContract.getDocumentId(b).substringBefore(':')
    } catch (e: Exception) {
        false
    }

    /** A new file [name] in [dir] holding [text]; null, with nothing left behind, when it couldn't be written. */
    private fun writeNote(dir: UniFile, name: String, text: String): UniFile? {
        val file = dir.createFile(name) ?: return null
        val written = try {
            file.openOutputStream().use { it.write(text.toByteArray()) }
            file.name == name
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Couldn't write $name in ${dir.name}" }
            false
        }
        if (written) return file
        file.delete()
        return null
    }

    /**
     * Renames the document at [uri] (on the device storage provider) to [name]; false, with its name put back, when the
     * provider gave it another one (it never replaces a file, it picks a free name).
     */
    private fun renameDocument(uri: Uri, name: String): Boolean {
        val renamed = try {
            DocumentsContract.renameDocument(context.contentResolver, uri, name) ?: uri
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Couldn't rename to $name" }
            return false
        }
        val actual = documentName(renamed)
        if (actual == name) return true
        if (actual != null && renamed != uri) {
            try {
                DocumentsContract.renameDocument(context.contentResolver, renamed, documentName(uri) ?: return false)
            } catch (e: Exception) {
                logcat(LogPriority.WARN, e) { "Couldn't rename $actual back" }
            }
        }
        return false
    }

    /** The name of the document at [uri] on the device storage provider, whose document ids end in it. */
    private fun documentName(uri: Uri): String? = try {
        DocumentsContract.getDocumentId(uri).substringAfterLast('/').takeIf { it.isNotEmpty() }
    } catch (e: Exception) {
        null
    }

    /**
     * How a file of a batch was settled: [placedAsFinal] when it took its final name, [guessed] when that is only because
     * a file has that name; [touched] folders changed.
     */
    private class BatchSettled(val placedAsFinal: Boolean, val touched: Set<String>, val guessed: Boolean = false)

    /**
     * Finishes [entry] of a batch into [dir] from [origin] (null: gone): a file there under the original name takes the
     * final name when free, else goes back to the origin, else shows up under a free name ([movingSteps]). Nothing there
     * under the original name: nothing to do. Null when it couldn't be told or done, so the note stays.
     */
    private fun settleBatchEntry(dir: UniFile, origin: UniFile?, entry: BatchEntry): BatchSettled? {
        val found = when (hasExact(dir, entry.originalName)) {
            null -> return null
            false -> return BatchSettled(
                placedAsFinal = hasExact(dir, entry.finalName) == true,
                touched = emptySet(),
                guessed = true,
            )
            true -> entries(dir)?.firstOrNull { it.name == entry.originalName } ?: return null
        }
        if (entry.size >= 0 && (found.isDirectory || found.size != entry.size)) {
            logcat(LogPriority.WARN) { "Left ${entry.originalName} in ${dir.name}: not the file that moved" }
            return BatchSettled(placedAsFinal = false, touched = emptySet())
        }
        val file = fileOf(found) ?: return null
        val steps = movingSteps(
            finalFree = isFree(dir, entry.finalName),
            sourceWhole = false,
            originFree = origin?.let { nameTaken(it, entry.originalName)?.not() ?: false },
        )
        val here = dir.uri.toString()
        steps.forEach { step ->
            when (step) {
                MovingStep.PLACE -> if (rename(file, entry.finalName)) {
                    logcat(LogPriority.INFO) { "Named ${entry.originalName} ${entry.finalName} in ${dir.name}" }
                    return BatchSettled(placedAsFinal = true, touched = setOf(here))
                }
                MovingStep.RETURN -> if (origin != null && moveFile(file, dir, origin) != null) {
                    logcat(LogPriority.INFO) { "Returned ${entry.originalName} to ${origin.name}" }
                    return BatchSettled(placedAsFinal = false, touched = setOf(here, origin.uri.toString()))
                }
                MovingStep.VISIBLE -> {
                    val taken = names(dir) ?: return null
                    val name = freeName(taken, entry.finalName)
                    if (rename(file, name)) {
                        logcat(LogPriority.WARN) { "Named ${entry.originalName} $name in ${dir.name}" }
                        return BatchSettled(placedAsFinal = false, touched = setOf(here))
                    }
                }
                MovingStep.DROP -> Unit
            }
        }
        logcat(LogPriority.WARN) { "Left ${entry.originalName} in ${dir.name}: nowhere to put it" }
        return null
    }

    /** Finishes the batch whose note [noteName] is in [dir]; returns the folders whose contents changed. */
    private fun recoverBatch(dir: UniFile, noteFile: UniFile, noteName: String): Set<String> {
        val note = when (val read = readNote(dir, noteName, BatchNote::decode)) {
            is NoteRead.Found -> read.note
            // Written and read back before anything moved: one that isn't a note never had files moved under it
            NoteRead.Missing -> {
                if (noteFile.delete()) logcat(LogPriority.INFO) { "Deleted $noteName in ${dir.name}: not a note" }
                return emptySet()
            }
            NoteRead.Unknown -> {
                logcat(LogPriority.WARN) { "Left $noteName in ${dir.name}: it couldn't be read" }
                return emptySet()
            }
        }
        // One listing: an entry with nothing under its original name has nothing left to do
        val present = names(dir)?.toHashSet() ?: return emptySet()
        val origin = folderAt(note.origin)
        val touched = HashSet<String>()
        var settled = true
        note.entries.filter { it.originalName in present }.forEach { entry ->
            val done = settleBatchEntry(dir, origin, entry)
            if (done == null) settled = false else touched += done.touched
        }
        if (settled && noteFile.delete()) logcat(LogPriority.INFO) { "Finished $noteName in ${dir.name}" }
        return touched
    }

    /**
     * Moves [file] from [from] into [to] as [name]. [file] keeps its name in [from] until it has left: on plain
     * storage one rename moves and names it, elsewhere it goes through a moving folder in [to] and is named there.
     * Within one folder it is a rename. Returns null with [file] back where it was when it couldn't (or, when even
     * that failed, left for [recover] or placed under a free name).
     */
    internal fun moveAs(file: UniFile, from: UniFile, to: UniFile, name: String): UniFile? {
        val original = file.name ?: return null
        if (from.uri == to.uri) {
            if (original == name) return file
            if (!isFree(to, name)) return null
            return file.takeIf { rename(it, name) }
        }
        if (!isFree(to, name)) return null
        if (original == name) return moveFile(file, from, to)
        renameInto(file, to, name)?.let { return it }

        val holder = createHolder(to, MovingNote(from.uri.toString(), original, name)) ?: return null
        moveFile(file, from, holder, alsoArrived = listOf(Place(to.uri.toString(), name)))
        return settle(holder, holder.name ?: "$MOVING$name", to).placed
    }

    /** A new moving folder in [to] holding [note], read back; null when it couldn't, with nothing left behind. */
    private fun createHolder(to: UniFile, note: MovingNote): UniFile? {
        val wanted = "$MOVING${note.finalName}"
        val freeHolderName = if (probe(to, wanted) == false) wanted else freeName(names(to) ?: return null, wanted)
        // A provider may hand back a folder that is already there: only an empty one is ours
        val holder = to.createDirectory(freeHolderName) ?: return null
        if (entries(holder)?.isEmpty() != true) {
            logcat(LogPriority.WARN) { "Not using ${holder.name} in ${to.name}: it isn't new" }
            return null
        }
        val written = try {
            holder.createFile(NOTE)?.openOutputStream()?.use { it.write(note.encode().toByteArray()) } != null
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Couldn't write ${holder.name}" }
            false
        }
        if (written && readNote(holder) == NoteRead.Found(note)) return holder
        val holderName = holder.name ?: "$MOVING${note.finalName}"
        logcat(LogPriority.WARN) { "Couldn't read back the note in $holderName" }
        removeHolder(holder, holderName, to)
        return null
    }

    private fun readNote(holder: UniFile): NoteRead<MovingNote> = readNote(holder, NOTE, MovingNote::decode)

    /** The note [name] in [dir]: missing when it isn't there or isn't one, unknown when it couldn't be read now. */
    private fun <T> readNote(dir: UniFile, name: String, decode: (String) -> T?): NoteRead<T> {
        val entry = (entries(dir) ?: return NoteRead.Unknown).firstOrNull { it.name == name } ?: return NoteRead.Missing
        val text = try {
            fileOf(entry)?.openInputStream()?.use { it.readBytes().decodeToString() }
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Couldn't read $name in ${dir.name}" }
            null
        } ?: return NoteRead.Unknown
        return decode(text)?.let { NoteRead.Found(it) } ?: NoteRead.Missing
    }

    private class Settled(val placed: UniFile?, val touched: Set<String>)

    /**
     * Finishes the moving folder [holder] in [dir] (see [Leftover]). Returns the file placed in [dir] under its final
     * name, and the folders whose contents changed.
     */
    private fun settle(holder: UniFile, holderName: String, dir: UniFile): Settled {
        // A copy into or out of the folder that was cut short goes first; inside it, nothing the cache sees changes
        val touched = (recoverDir(holder) - holder.uri.toString()).toMutableSet()
        val entries = entries(holder) ?: return Settled(null, touched)
        if (holderEmpty(entries.map { it.name })) {
            removeHolder(holder, holderName, dir)
            touched += dir.uri.toString()
            return Settled(null, touched)
        }
        val note = when (val read = readNote(holder)) {
            is NoteRead.Found -> read.note
            NoteRead.Missing -> null
            NoteRead.Unknown -> {
                // Maybe readable later: nothing is decided without it
                logcat(LogPriority.WARN) { "Left $holderName in ${dir.name}: its note couldn't be read" }
                return Settled(null, touched)
            }
        }
        val origin = note?.let { folderAt(it.origin) }
        var placed: UniFile? = null
        // A leftover the recovery above couldn't settle keeps the folder
        var left = entries.count { Leftover.of(it.name) != null }
        entries.filter { it.name != NOTE && Leftover.of(it.name) == null }.forEach { entry ->
            val child = fileOf(entry)
            if (child == null) {
                left++
                return@forEach
            }
            if (note == null) {
                // Written and read back before anything moved in; without it the file still mustn't stay hidden
                val name = holderName.removePrefix(MOVING).ifEmpty { entry.name }
                if (placeVisible(child, holder, holderName, dir, name, entry.name)) {
                    touched += dir.uri.toString()
                } else {
                    left++
                }
                return@forEach
            }
            val source = origin?.let { fileAt(it, note.originalName) }
            val steps = movingSteps(
                finalFree = isFree(dir, note.finalName),
                sourceWhole = source != null && sameContent(source, child),
                originFree = origin?.let { nameTaken(it, note.originalName)?.not() ?: false },
            )
            val done = steps.any { step ->
                when (step) {
                    MovingStep.DROP -> discard(child, holder, entry.name).also {
                        if (it) logcat(LogPriority.INFO) { "Dropped ${entry.name}: its source is still at its origin" }
                    }
                    MovingStep.PLACE -> placeFrom(child, holder, dir, note.finalName)?.also {
                        placed = it
                        touched += dir.uri.toString()
                        logcat(LogPriority.INFO) { "Placed ${note.finalName} from $holderName in ${dir.name}" }
                    } != null
                    MovingStep.RETURN -> origin?.let { home ->
                        placeFrom(child, holder, home, note.originalName)?.also {
                            touched += home.uri.toString()
                            logcat(LogPriority.INFO) { "Returned ${note.originalName} to ${home.name}" }
                        }
                    } != null
                    MovingStep.VISIBLE -> placeVisible(
                        child,
                        holder,
                        holderName,
                        dir,
                        note.finalName,
                        entry.name,
                    ).also {
                        if (it) touched += dir.uri.toString()
                    }
                }
            }
            if (!done) {
                left++
                logcat(LogPriority.WARN) { "Left $holderName/${entry.name} in ${dir.name}: nowhere to put it" }
            }
        }
        // Emptied just now, so it can go
        if (left == 0) removeHolder(holder, holderName, dir)
        return Settled(placed, touched)
    }

    /** The last resort for a file in a moving folder: placed in [dir] under a free name based on [name]. */
    private fun placeVisible(
        child: UniFile,
        holder: UniFile,
        holderName: String,
        dir: UniFile,
        name: String,
        current: String,
    ): Boolean {
        val taken = names(dir) ?: return false
        // A folder named like an archive, or the reverse, would hide it from the reader
        val base = when {
            child.isDirectory -> name.removeSuffix(".cbz")
            current.endsWith(".cbz", ignoreCase = true) && !name.endsWith(".cbz", ignoreCase = true) -> "$name.cbz"
            else -> name
        }
        val freeName = freeName(taken, base)
        val placed = placeFrom(child, holder, dir, freeName) != null
        if (placed) logcat(LogPriority.WARN) { "Placed $current from $holderName in ${dir.name} as $freeName" }
        return placed
    }

    /** Names [file] (in [holder]) [name] and moves it up into [dir]. */
    private fun placeFrom(file: UniFile, holder: UniFile, dir: UniFile, name: String): UniFile? {
        if (!isFree(dir, name)) return null
        if (file.name != name && !rename(file, name)) return null
        return moveFile(file, holder, dir)
    }

    /**
     * Deletes a moving folder [holder] ([name], in [dir]) holding nothing else: its note, then the folder only if
     * nothing is left in it.
     */
    private fun removeHolder(holder: UniFile, name: String, dir: UniFile) {
        fileAt(holder, NOTE)?.delete()
        if (deleteEmptyDir(holder)) {
            logcat(LogPriority.INFO) { "Removed the emptied $name in ${dir.name}" }
        } else {
            logcat(LogPriority.WARN) { "Couldn't remove $name in ${dir.name}" }
        }
    }

    /**
     * Deletes [file] (named [name] in [dir]) after renaming it an unfinished copy, so a delete cut short never leaves
     * part of it under a name a recovery would place. True when it is fully gone. False either with it untouched (it
     * couldn't be renamed) or, when the delete stopped part way, with what is left hidden as an unfinished copy that
     * the next recovery deletes.
     */
    private fun discard(file: UniFile, dir: UniFile, name: String): Boolean = hide(file, dir, name)?.let { hidden ->
        if (file.delete()) return@let true
        logcat(LogPriority.WARN) { "Couldn't fully delete $hidden in ${dir.name}, left to the next recovery" }
        false
    } ?: false

    /** Renames [file] (named [name] in [dir]) an unfinished copy; the new name, or null with it untouched. */
    private fun hide(file: UniFile, dir: UniFile, name: String): String? {
        val taken = names(dir) ?: return null
        val tmpName = freeName(taken, "$COPYING$name")
        return tmpName.takeIf { rename(file, it) }
    }

    /**
     * Deletes [file] in [dir] as [discard] does. True once it is no longer a download: deleted, or, when the delete
     * stopped part way, hidden as an unfinished copy that the next recovery deletes. False, with it untouched under
     * its name, when it couldn't be renamed.
     */
    internal fun delete(file: UniFile, dir: UniFile): Boolean {
        val name = file.name ?: return false
        val hidden = hide(file, dir, name) ?: return false
        if (!file.delete()) {
            logcat(LogPriority.WARN) {
                "Couldn't fully delete $hidden in ${dir.name}, left to recovery"
            }
        }
        return true
    }

    /**
     * Deletes the folder [dir] only if it is empty: rmdir on plain storage; elsewhere a delete takes the contents
     * too, so a listing must read empty first (a failed listing isn't empty).
     */
    private fun deleteEmptyDir(dir: UniFile): Boolean {
        dir.uri.takeIf { it.scheme == "file" }?.path?.let { return File(it).delete() }
        if (entries(dir)?.isEmpty() != true) return false
        return dir.delete()
    }

    /** The folder at [uri], if it is there. */
    private fun folderAt(uri: String): UniFile? = try {
        UniFile.fromUri(context, Uri.parse(uri))?.takeIf { it.isDirectory }
    } catch (e: Exception) {
        null
    }

    /**
     * Whether [a] and [b] hold the same bytes: the same kind and sizes first, and only then a hash of each file, so
     * copies that differ in size are told apart without reading them. A folder compares its files by name. Stops
     * reading when the caller is cancelled.
     */
    internal suspend fun identical(a: UniFile, b: UniFile): Boolean {
        if (a.isDirectory != b.isDirectory) return false
        if (!a.isDirectory) return sameSize(a.length(), b.length()) && sameDigest(a.uri, b.uri)
        val left = entries(a)?.sortedBy { it.name } ?: return false
        val right = entries(b)?.sortedBy { it.name } ?: return false
        if (left.size != right.size) return false
        val pairs = left.zip(right)
        if (pairs.any { (x, y) -> x.isDirectory || y.isDirectory || x.name != y.name || !sameSize(x.size, y.size) }) {
            return false
        }
        return pairs.all { (x, y) -> sameDigest(x.uri, y.uri) }
    }

    private suspend fun sameDigest(a: Uri, b: Uri): Boolean {
        val first = digest(a) ?: return false
        val second = digest(b) ?: return false
        return first.contentEquals(second)
    }

    private suspend fun digest(uri: Uri): ByteArray? = try {
        val digest = MessageDigest.getInstance("SHA-256")
        val coroutine = currentCoroutineContext()
        context.contentResolver.openInputStream(uri)?.use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                coroutine.ensureActive()
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
            digest.digest()
        }
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        logcat(LogPriority.WARN, e) { "Couldn't read $uri" }
        null
    }

    /** Same kind, and the same known length, or for a folder as many files as large. */
    private fun sameContent(a: UniFile, b: UniFile): Boolean {
        if (a.isDirectory != b.isDirectory) return false
        if (!a.isDirectory) return sameSize(a.length(), b.length())
        return copyComplete(tally(a.uri), tally(b.uri))
    }

    /** The files under the folder at [uri], all levels; null when a listing failed or a size is unknown. */
    private fun tally(uri: Uri): Tally? {
        val listed = entries(uri) ?: return null
        val (folders, files) = listed.partition { it.isDirectory }
        return tallyOf(files.map { it.size }, folders.map { tally(it.uri) ?: return null })
    }

    /**
     * Renames [file] to [name] in its folder. False when it couldn't, also when the provider gave it another name
     * (SAF renames onto a taken name as "<name> (1)"), which is undone. Plain storage's rename replaces a file, so
     * the name is checked right before.
     */
    private fun rename(file: UniFile, name: String): Boolean {
        val before = file.name
        val path = file.uri.takeIf { it.scheme == "file" }?.path
        if (path != null && name != before) {
            val parent = File(path).parentFile ?: return false
            if (File(parent, name).exists()) {
                // Only the file itself may answer, on case-insensitive storage for a name differing only in case
                val listed = parent.list() ?: return false
                if (name in listed || !name.equals(before, ignoreCase = true)) return false
            }
        }
        if (file.renameTo(name) && file.name == name) return true
        if (before != null && file.name != before) file.renameTo(before)
        return false
    }

    /** One rename(2) from [file]'s folder into [to] as [name], when both are plain storage. */
    private fun renameInto(file: UniFile, to: UniFile, name: String): UniFile? {
        val sourcePath = file.uri.takeIf { it.scheme == "file" }?.path ?: return null
        val targetPath = to.uri.takeIf { it.scheme == "file" }?.path ?: return null
        return try {
            val target = File(targetPath, name)
            // rename(2) replaces an existing target, so it's checked right before
            if (!target.exists() && File(sourcePath).renameTo(target)) UniFile.fromFile(target) else null
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Couldn't rename ${file.name} into place" }
            null
        }
    }

    /**
     * Puts [file] (in [from]) into [to] as [name] in place of [existing] (files in [to]): the one of them holding
     * [name] (ignoring case) is set aside in place first as `.neiro-replaced-<name>` ([Leftover.Replaced], named after
     * the incoming copy, so a recovery tells by [name] alone whether it arrived), [file] moves in ([copy]: is copied),
     * then the copy set aside and the others are deleted. When [file] can't come in, the copy set aside gets its name
     * back. Refused when another file has [name] ignoring case. Returns the file under [name], or null.
     */
    internal fun replace(
        file: UniFile,
        from: UniFile,
        to: UniFile,
        name: String,
        existing: List<UniFile>,
        copy: Boolean,
    ): UniFile? {
        val others = existing.distinctBy { it.uri }
        val blocking = others.firstOrNull { it.name.equals(name, ignoreCase = true) }
        val blockingName = blocking?.name
        val present = names(to) ?: return null
        // Another file of that name in another case would look like the incoming copy to a recovery
        if (caseClash(present, name, blockingName)) {
            logcat(LogPriority.WARN) { "Not replacing $name in ${to.name}: another file differs only in case" }
            return null
        }
        if (blocking != null) {
            val asideName = "$REPLACED$name"
            if (blockingName == null || !isFree(to, asideName) || !rename(blocking, asideName)) return null
        }
        val placed = if (copy) copyAs(file, from, to, name) else moveAs(file, from, to, name)
        if (blocking != null && blockingName != null) {
            val action = if (placed != null) LeftoverAction.DELETE else asideAction(hasExact(to, name))
            when (action) {
                LeftoverAction.DELETE -> if (!blocking.delete()) {
                    // Deleted by the next recover, as the name it made way for is taken
                    logcat(LogPriority.WARN) { "Couldn't delete the replaced $blockingName" }
                }
                LeftoverAction.RESTORE -> if (!rename(blocking, blockingName)) {
                    logcat(LogPriority.WARN) { "Couldn't restore $blockingName" }
                }
                LeftoverAction.LEAVE -> logcat(LogPriority.WARN) { "Left the replaced $blockingName set aside" }
            }
        }
        if (placed == null) return null
        others.filter { it !== blocking }.forEach { old ->
            if (!old.delete() && old.exists()) logcat(LogPriority.WARN) { "Couldn't delete the replaced ${old.name}" }
        }
        return placed
    }

    /**
     * Finishes what interrupted moves left in [folders] (see [Leftover]) and updates the cache: when anything changed,
     * each folder's manga (null: a folder the cache doesn't know, as Local source's) is read again from disk; a change
     * in any other folder renews the whole cache. Call inside [withFileLock].
     */
    internal suspend fun recover(vararg folders: Pair<UniFile?, Manga?>) {
        val touched = HashSet<String>()
        folders.forEach { (dir, _) -> if (dir != null) touched += recoverDir(dir) }
        if (touched.isEmpty()) return
        val known = folders.mapNotNullTo(HashSet()) { it.first?.uri?.toString() }
        refresh(*folders)
        if (touched.any { it !in known }) downloadCache.invalidateCache()
    }

    /**
     * Recovers the leftovers in [dir]; returns the uris of the folders whose contents changed.
     */
    private fun recoverDir(dir: UniFile): Set<String> {
        val touched = HashSet<String>()
        val found = entries(dir).orEmpty().mapNotNull { entry ->
            Leftover.of(entry.name)?.let { entry to it }
        }
        if (found.isEmpty()) return touched
        val here = dir.uri.toString()
        // Moving folders first (an incoming file takes its name before the copy it replaced is looked at), notes last
        val order = found.sortedBy { (_, leftover) ->
            when (leftover) {
                Leftover.Moving, Leftover.Batch -> 0
                is Leftover.MovedNote -> 2
                else -> 1
            }
        }
        val movedNames = found.mapNotNullTo(HashSet()) { (it.second as? Leftover.Moved)?.name }
        order.forEach { (entry, leftover) ->
            val file = fileOf(entry) ?: return@forEach
            when (leftover) {
                Leftover.Copying -> if (file.delete()) {
                    touched += here
                    logcat(LogPriority.INFO) { "Deleted the unfinished copy ${entry.name} in ${dir.name}" }
                }
                Leftover.Moving -> if (entry.isDirectory) touched += settle(file, entry.name, dir).touched
                Leftover.Batch -> if (!entry.isDirectory) touched += recoverBatch(dir, file, entry.name)
                is Leftover.Replaced -> when (asideAction(hasExact(dir, leftover.name))) {
                    LeftoverAction.DELETE -> if (file.delete()) {
                        touched += here
                        logcat(LogPriority.INFO) { "Deleted ${entry.name} in ${dir.name}: ${leftover.name} is in" }
                    }
                    LeftoverAction.RESTORE -> if (rename(file, leftover.name)) {
                        touched += here
                        logcat(LogPriority.INFO) { "Restored ${leftover.name} in ${dir.name}" }
                    }
                    LeftoverAction.LEAVE -> Unit
                }
                is Leftover.Moved -> if (recoverMoved(dir, file, leftover.name)) touched += here
                is Leftover.MovedNote -> if (leftover.name !in movedNames && file.delete()) {
                    logcat(LogPriority.INFO) { "Deleted the note ${entry.name} in ${dir.name}" }
                }
                is Leftover.Staged -> {
                    val taken = names(dir) ?: return@forEach
                    val name = freeName(taken, leftover.name)
                    if (rename(file, name)) {
                        touched += here
                        logcat(LogPriority.INFO) { "Restored ${entry.name} in ${dir.name} as $name" }
                    }
                }
            }
        }
        if (touched.isNotEmpty()) touched += here
        return touched
    }

    /** A `.neiro-moved-` source: deleted when its copy arrived, else renamed back (see [movedAction]). */
    private fun recoverMoved(dir: UniFile, file: UniFile, name: String): Boolean {
        val note = readNote(dir, "$MOVED_NOTE$name", MovedNote::decode)
        val home = hasExact(dir, name)
        val arrived = if (home == true) {
            true
        } else {
            when (note) {
                NoteRead.Unknown -> null
                NoteRead.Missing -> false
                is NoteRead.Found -> arrivedAt(note.note)
            }
        }
        val changed = when (movedAction(arrived, if (home == null) null else isFree(dir, name))) {
            LeftoverAction.DELETE -> file.delete().also {
                if (it) logcat(LogPriority.INFO) { "Deleted the moved $name in ${dir.name}: its copy is in place" }
            }
            LeftoverAction.RESTORE -> rename(file, name).also {
                if (it) logcat(LogPriority.WARN) { "Restored the moved $name in ${dir.name}: no copy found" }
            }
            LeftoverAction.LEAVE -> false
        }
        if (changed) fileAt(dir, "$MOVED_NOTE$name")?.delete()
        return changed
    }

    /** Whether the copy [note] names is at any of its places; null when a place couldn't be checked. */
    private fun arrivedAt(note: MovedNote): Boolean? {
        val found = note.places.map { place -> folderAt(place.folder)?.let { hasExact(it, place.name) } }
        return when {
            true in found -> true
            found.all { it == false } -> false
            else -> null
        }
    }

    /**
     * In the background once per process after the app starts: recovers the leftovers in every manga folder of the
     * downloads and Local source folders, so a move cut short never stays hidden. Folders are listed without the lock;
     * it is taken only to recover one holding a `.neiro-` entry. A download folder the recovery leaves empty is
     * removed, and its source folder after it when that is left empty too, unless the download queue may write there
     * ([queued]); folders under Local source's are never removed.
     */
    fun sweepOnce() {
        if (!swept.compareAndSet(false, true)) return
        scope.launch(Dispatchers.IO) {
            try {
                sweep()
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e) { "Failed to recover interrupted download moves" }
            }
        }
    }

    private suspend fun sweep() {
        val touched = HashSet<String>()

        /**
         * Recovers [parent]'s manga folders; returns whether it removed one it emptied. [sourceDirName] null: Local
         * source's folder, where nothing is removed (an empty folder there may be the user's).
         */
        suspend fun sweepMangaDirs(parent: Uri, sourceDirName: String?): Boolean {
            var removed = false
            entries(parent)?.filter { it.isDirectory && !it.name.startsWith(PREFIX) }?.forEach { mangaDir ->
                val listed = entries(mangaDir.uri) ?: return@forEach
                if (listed.none { it.name.startsWith(PREFIX) }) return@forEach
                val dir = fileOf(mangaDir) ?: return@forEach
                // Listed again under the lock: a migration may have finished with it meanwhile
                withFileLock {
                    touched += recoverDir(dir)
                    if (sourceDirName != null && !queued(sourceDirName, mangaDir.name) && deleteEmptyDir(dir)) {
                        removed = true
                        touched += dir.uri.toString()
                        logcat(LogPriority.INFO) { "Removed the emptied folder ${mangaDir.name}" }
                    }
                }
            }
            return removed
        }
        storageManager.getDownloadsDirectory()?.let { entries(it) }?.filter { it.isDirectory }?.forEach { sourceDir ->
            if (!sweepMangaDirs(sourceDir.uri, sourceDir.name)) return@forEach
            val dir = fileOf(sourceDir) ?: return@forEach
            withFileLock {
                if (!queued(sourceDir.name, null) && deleteEmptyDir(dir)) {
                    touched += dir.uri.toString()
                    logcat(LogPriority.INFO) { "Removed the emptied folder ${sourceDir.name}" }
                }
            }
        }
        val localRoot = storageManager.getLocalSourceDirectory()
        if (localRoot != null) sweepMangaDirs(localRoot.uri, null)
        // A file the Local sweep sent home to a download folder changes the downloads too; a removed folder leaves it
        val localUri = localRoot?.uri?.toString()
        if (touched.any { localUri == null || !underFolder(it, localUri) }) {
            logcat(LogPriority.INFO) { "Recovered interrupted download moves; renewing the download cache" }
            downloadCache.invalidateCache()
        }
    }

    /**
     * Whether the download queue holds a chapter that downloads into the source folder [sourceDirName] (and the manga
     * folder [mangaDirName], unless null). The Downloader doesn't take the file lock: it may be about to create a
     * folder in one that lists empty now.
     */
    private fun queued(sourceDirName: String, mangaDirName: String?): Boolean =
        downloadManager.queueState.value.any { download ->
            provider.getSourceDirName(download.source).equals(sourceDirName, ignoreCase = true) &&
                (
                    mangaDirName == null ||
                        provider.getMangaDirName(download.manga.title).equals(mangaDirName, ignoreCase = true)
                    )
        }

    /**
     * Recovers [folders] (see [recover]) when any of them holds a `.neiro-` entry; otherwise doesn't take the lock.
     * Waiting for it can be cancelled.
     */
    internal suspend fun recoverIfNeeded(vararg folders: Pair<UniFile?, Manga?>) {
        val needed = folders.any { (dir, _) -> dir != null && names(dir)?.any { it.startsWith(PREFIX) } == true }
        if (needed) withFileLock { recover(*folders) }
    }

    /** Makes the cache's entry for [manga] match what [dir] holds now (Mihon's renew, without our own leftovers). */
    private suspend fun resync(manga: Manga, dir: UniFile) {
        val listed = entries(dir) ?: return
        downloadCache.removeManga(manga)
        listed.filter { entry ->
            !entry.name.startsWith(PREFIX) &&
                !entry.name.endsWith(Downloader.TMP_DIR_SUFFIX) &&
                (entry.isDirectory || entry.name.endsWith(".cbz"))
        }.forEach { downloadCache.addChapter(cacheName(it.name), dir, manga) }
    }

    /** Reads each of [folders]' manga (null: not in the cache) into the cache again from disk. */
    internal suspend fun refresh(vararg folders: Pair<UniFile?, Manga?>) {
        folders.forEach { (dir, manga) -> if (dir != null && manga != null) resync(manga, dir) }
    }

    /** The cache knows an archive by its name without `.cbz`. */
    private fun cacheName(fileName: String) =
        if (fileName.endsWith(".cbz", ignoreCase = true)) fileName.dropLast(4) else fileName

    /**
     * "<name> (2)", "<name> (3)", ... keeping a .cbz extension; [fileName] itself if free. Free in all of [dirs]; null
     * when one couldn't be listed.
     */
    internal fun freeName(vararg dirs: UniFile, fileName: String): String? =
        freeName(dirs.flatMap { names(it) ?: return null }, fileName)

    /** As above, with the names already listed. */
    private fun freeName(names: List<String>, fileName: String): String {
        val taken = names.mapTo(HashSet()) { it.lowercase() }
        if (fileName.lowercase() !in taken) return fileName
        val extension = fileName.substringAfterLast('.', "").takeIf { it.equals("cbz", ignoreCase = true) }
        val base = if (extension != null) fileName.substringBeforeLast('.') else fileName
        return generateSequence(2) { it + 1 }
            .map { n -> "$base ($n)" + (extension?.let { ".$it" }.orEmpty()) }
            .first { it.lowercase() !in taken }
    }

    /**
     * Moves [file] from [from] into [to] under its own name, never replacing anything there: a rename on plain
     * storage, a provider move on SAF, else a verified copy, then the source is renamed `.neiro-moved-` (with a note
     * naming the copy's place and [alsoArrived], where it may end up) and deleted. Returns the file at its new place,
     * or null with [file] untouched.
     */
    internal fun moveFile(
        file: UniFile,
        from: UniFile,
        to: UniFile,
        alsoArrived: List<Place> = emptyList(),
    ): UniFile? {
        val name = file.name ?: return null
        if (!isFree(to, name)) return null
        renameInto(file, to, name)?.let { return it }
        try {
            if (DocumentsContract.isDocumentUri(context, file.uri) &&
                DocumentsContract.isDocumentUri(context, to.uri)
            ) {
                // Fails rather than replace an existing document
                DocumentsContract.moveDocument(context.contentResolver, file.uri, from.uri, to.uri)
                    ?.let { return UniFile.fromUri(context, it) }
            }
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Couldn't move $name directly, copying" }
            // A provider can fail after the move itself
            val arrived = fileAt(to, name)
            if (arrived != null && hasExact(from, name) == false) return arrived
        }
        // The source must be markable before a copy takes its name in [to]
        if (!isFree(from, "$MOVED_NOTE$name") || !isFree(from, "$MOVED$name")) return null
        val copy = copyAs(file, from, to, name) ?: return null
        if (!retire(file, from, name, listOf(Place(to.uri.toString(), name)) + alsoArrived)) {
            // The source couldn't be marked, so the move is undone: the copy (ours, made just now) goes
            if (!discard(copy, to, name)) logcat(LogPriority.WARN) { "Couldn't remove the copy of $name in ${to.name}" }
            return null
        }
        return copy
    }

    /**
     * Deletes a source whose copy is in place: a note naming [places] first, then the source renamed
     * `.neiro-moved-<name>`, so a delete cut short never leaves part of a chapter under its name. False with the
     * source as it was when it couldn't be marked.
     */
    private fun retire(file: UniFile, from: UniFile, name: String, places: List<Place>): Boolean {
        val noteName = "$MOVED_NOTE$name"
        val movedName = "$MOVED$name"
        if (!isFree(from, noteName) || !isFree(from, movedName)) return false
        val note = MovedNote(places)
        val written = try {
            from.createFile(noteName)?.openOutputStream()?.use { it.write(note.encode().toByteArray()) } != null
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Couldn't write $noteName" }
            false
        }
        if (!written || readNote(from, noteName, MovedNote::decode) != NoteRead.Found(note) ||
            !rename(file, movedName)
        ) {
            fileAt(from, noteName)?.delete()
            return false
        }
        if (file.delete()) {
            fileAt(from, noteName)?.delete()
        } else {
            // Recovered later: the copy is in place, so what's left of the source goes
            logcat(LogPriority.WARN) { "Couldn't fully delete the moved $name in ${from.name}" }
        }
        return true
    }

    /** Copies [file] into [to] as [name] through a temporary name. Returns the copy, or null with nothing left. */
    internal fun copyAs(file: UniFile, from: UniFile, to: UniFile, name: String): UniFile? {
        if (!isFree(to, name)) return null
        val tmpName = freeName(to, from, fileName = "$COPYING$name") ?: return null
        val copied = try {
            copy(file, to, tmpName)
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Failed to copy ${file.name}" }
            null
        }
        // A folder copy is checked against its source as a whole: SAF may rename files on the way (.jpeg -> .jpg)
        val whole = copied != null && (!file.isDirectory || copyComplete(tally(file.uri), tally(copied.uri)))
        if (copied == null || !whole || !isFree(to, name) || !rename(copied, name)) {
            if (copied != null && !whole) logcat(LogPriority.WARN) { "The copy of ${file.name} isn't whole, removed" }
            (copied ?: fileAt(to, tmpName))?.takeIf { it.name.orEmpty().startsWith(COPYING) }?.delete()
            return null
        }
        return copied
    }

    /** [inFolder]: a file inside a copied folder, which the folder's tally checks as a whole ([copiedSizeOk]). */
    private fun copy(file: UniFile, to: UniFile, name: String, inFolder: Boolean = false): UniFile? {
        if (file.isDirectory) {
            val children = entries(file.uri) ?: return null
            val dir = to.createDirectory(name) ?: return null
            children.forEach { entry ->
                val child = fileOf(entry) ?: return null
                copy(child, dir, entry.name, inFolder = true) ?: return null
            }
            return dir
        }
        val target = to.createFile(name) ?: return null
        file.openInputStream().use { input -> target.openOutputStream().use { input.copyTo(it) } }
        return target.takeIf { copiedSizeOk(it.length(), file.length(), inFolder) }
    }

    /**
     * The size in bytes of each file in [dir] by name, a folder's being the sum of the files in it. One listing per
     * folder, so it stays quick on shared storage. Unknown sizes count as 0.
     */
    internal fun sizes(dir: UniFile): Map<String, Long> = entries(dir).orEmpty().associate { entry ->
        entry.name to if (entry.isDirectory) {
            entries(entry.uri).orEmpty().sumOf { it.size.coerceAtLeast(0) }
        } else {
            entry.size.coerceAtLeast(0)
        }
    }

    /**
     * Deletes [manga]'s download folder once it's empty, and the source's folder after it, like a delete does. Only
     * ever an empty folder ([deleteEmptyDir]), and none the download queue is about to download into ([queued]).
     */
    internal suspend fun removeIfEmpty(manga: Manga, source: Source, mangaDir: UniFile) {
        val sourceDirName = provider.getSourceDirName(source)
        if (queued(sourceDirName, provider.getMangaDirName(manga.title)) || !deleteEmptyDir(mangaDir)) return
        downloadCache.removeManga(manga)
        provider.findSourceDir(source)?.takeIf { !queued(sourceDirName, null) && deleteEmptyDir(it) }?.let {
            downloadCache.removeSource(source)
        }
    }
}
