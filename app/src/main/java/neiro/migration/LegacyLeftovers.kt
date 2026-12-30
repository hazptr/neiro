package neiro.migration

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import logcat.LogPriority
import neiro.downloads.Listing
import neiro.downloads.MoveFs
import neiro.downloads.Node
import neiro.downloads.collisionKey
import tachiyomi.core.common.util.system.logcat

/**
 * Names of files in flight that Neiro up to 0.21.3.36 wrote, dot-prefixed so Local source and the moves skip them. No
 * longer written ([neiro.downloads.DownloadMoves] moves every download now); what [LegacyLeftovers] does with each it
 * finds after an upgrade:
 * - `.neiro-moving-<name>/`: a folder holding one file on its way into the folder around it, with a [MovingNote] naming
 *   its origin folder and both its names. A copy whose source is still whole at the origin is deleted. Final name free:
 *   the file takes it. Taken: the file goes back to its origin under its own name (when a rename can take it there).
 *   Neither: it is placed under a free name next to the final one. Nothing but a note in it: removed.
 * - `.neiro-replaced-<name>`: a copy set aside in place for an incoming one. `<name>` there again (exactly): deleted
 *   (the incoming copy is in). Absent: renamed back.
 * - `.neiro-moved-<name>`: a source already copied to its destination, renamed before its delete, with a
 *   `.neiro-movedto-<name>` [MovedNote] naming where the copy went. A copy there (or `<name>` back home) as large as it,
 *   all levels down: deleted. Else renamed back.
 * - `.neiro-copying-<name>`: an unfinished copy, its source untouched: deleted.
 * - `.neiro-batch-<n>`: a [BatchNote] in the folder a batch of files moved into, each under its own name and then
 *   renamed. A listed file still here under its original name, as large as it left, takes its final name when free,
 *   else goes back to the origin, else stays and is logged. A folder entry (no size) whose name is one of the series'
 *   chapters' isn't known to be the moved one: it stays and is logged. All decided: the note goes.
 */
internal sealed interface Leftover {
    data object Moving : Leftover
    data class Replaced(val name: String) : Leftover
    data class Moved(val name: String) : Leftover
    data class MovedNote(val name: String) : Leftover
    data object Copying : Leftover
    data object Batch : Leftover

    companion object {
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
            }
        }
    }
}

private const val MOVING = ".neiro-moving-"
private const val REPLACED = ".neiro-replaced-"
private const val MOVED = ".neiro-moved-"
private const val MOVED_NOTE = ".neiro-movedto-"
private const val COPYING = ".neiro-copying-"
private const val BATCH = ".neiro-batch-"

/** The note in a moving folder. */
private const val NOTE = ".neiro-origin"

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
 * A file of a 0.21.3.36 batch: it left its origin as [originalName] and was then to be named [finalName]. [size]: a
 * file's size when it left; -1 for a folder.
 */
@Serializable
internal data class BatchEntry(val originalName: String, val finalName: String, val size: Long = -1)

/** The files of a 0.21.3.36 batch moving from [origin] (a folder's uri) into the folder holding this note. */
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

/** A folder's uri and a name in it. */
@Serializable
internal data class MovedPlace(val folder: String, val name: String)

/** Where the copy of a `.neiro-moved-` source went: any of [places] holding it means it arrived. */
@Serializable
internal data class MovedNote(val places: List<MovedPlace>) {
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
 * A source renamed before its delete after a copy: deleted once the copy is known to have [arrived] whole, else renamed
 * back when its name is free ([nameFree]). Null: couldn't be told, left.
 */
internal fun movedAction(arrived: Boolean?, nameFree: Boolean?): LeftoverAction = when {
    arrived == true -> LeftoverAction.DELETE
    arrived == false && nameFree == true -> LeftoverAction.RESTORE
    else -> LeftoverAction.LEAVE
}

/** Whether a moving folder listed as [names] holds nothing but its note (null: couldn't be listed, so no). */
internal fun holderEmpty(names: List<String>?): Boolean = names != null && names.all { it == NOTE }

/**
 * Settles what Neiro up to 0.21.3.36 left in a folder when it stopped part way (see [Leftover]), over [fs]. Run after
 * the journals of the same folders, holding their folder locks. [chapterNames]: the collision keys of the chapters of
 * the series whose download folder is the given one; null when that series isn't known.
 */
internal class LegacyLeftovers(private val fs: MoveFs, private val chapterNames: suspend (String) -> Set<String>?) {

    /** Settles the leftovers in [dir]; returns the uris of the folders whose contents changed. */
    suspend fun recover(dir: String): Set<String> {
        val touched = HashSet<String>()
        val nodes = (fs.list(dir) as? Listing.Listed)?.nodes ?: return touched
        val found = nodes.mapNotNull { node -> Leftover.of(node.name)?.let { node to it } }
        if (found.isEmpty()) return touched
        // Moving folders first (an incoming file takes its name before the copy it replaced is looked at), notes last
        val order = found.sortedBy { (_, leftover) ->
            when (leftover) {
                Leftover.Moving, Leftover.Batch -> 0
                is Leftover.MovedNote -> 2
                else -> 1
            }
        }
        val movedNames = found.mapNotNullTo(HashSet()) { (it.second as? Leftover.Moved)?.name }
        order.forEach { (node, leftover) ->
            when (leftover) {
                Leftover.Copying -> if (fs.delete(dir, node.name)) {
                    touched += dir
                    logcat(LogPriority.INFO) { "Deleted the unfinished copy ${node.name}" }
                }

                Leftover.Moving -> if (node.isDirectory) touched += settleHolder(dir, node.name)

                Leftover.Batch -> if (!node.isDirectory) touched += recoverBatch(dir, node.name)

                is Leftover.Replaced -> when (asideAction(hasExact(dir, leftover.name))) {
                    LeftoverAction.DELETE -> if (fs.delete(dir, node.name)) touched += dir
                    LeftoverAction.RESTORE -> if (fs.rename(dir, node.name, leftover.name)) touched += dir
                    LeftoverAction.LEAVE -> Unit
                }

                is Leftover.Moved -> if (recoverMoved(dir, node.name, leftover.name)) touched += dir

                is Leftover.MovedNote -> if (leftover.name !in movedNames && fs.delete(dir, node.name)) {
                    logcat(LogPriority.INFO) { "Deleted the note ${node.name}" }
                }
            }
        }
        if (touched.isNotEmpty()) touched += dir
        return touched
    }

    private fun nodes(dir: String): List<Node>? = (fs.list(dir) as? Listing.Listed)?.nodes

    /** Whether [dir] has exactly [name]; null when that couldn't be told. */
    private fun hasExact(dir: String, name: String): Boolean? =
        if (fs.probe(dir, name) == false) false else nodes(dir)?.any { it.name == name }

    /** Whether [dir] has [name] ignoring case; null when that couldn't be told. */
    private fun taken(dir: String, name: String): Boolean? {
        if (fs.probe(dir, name) == true) return true
        return nodes(dir)?.any { it.name.equals(name, ignoreCase = true) }
    }

    private fun readText(dir: String, name: String): String? = fs.read(dir, name)

    /** Finishes the moving folder [holderName] in [dir]; returns the folders whose contents changed. */
    private suspend fun settleHolder(dir: String, holderName: String): Set<String> {
        val holder = fs.child(dir, holderName) ?: return emptySet()
        // A copy into or out of the folder that was cut short goes first; inside it, nothing the cache sees changes
        val touched = (recover(holder) - holder).toMutableSet()
        val entries = nodes(holder) ?: return touched
        if (holderEmpty(entries.map { it.name })) {
            removeHolder(dir, holder, holderName)
            touched += dir
            return touched
        }
        val note = if (entries.any { it.name == NOTE }) {
            // Maybe readable later: nothing is decided without it
            val text = readText(holder, NOTE) ?: return touched
            MovingNote.decode(text)
        } else {
            null
        }
        val origin = note?.origin?.takeIf { fs.list(it) is Listing.Listed }
        var left = entries.count { Leftover.of(it.name) != null }
        entries.filter { it.name != NOTE && Leftover.of(it.name) == null }.forEach { entry ->
            if (note == null) {
                // Written and read back before anything moved in; without it the file still mustn't stay hidden
                val name = holderName.removePrefix(MOVING).ifEmpty { entry.name }
                if (placeVisible(entry, holder, dir, name)) touched += dir else left++
                return@forEach
            }
            val sourceWhole = origin != null && hasExact(origin, note.originalName) == true &&
                fs.sameContent(origin, note.originalName, holder, entry.name)
            val steps = movingSteps(
                finalFree = taken(dir, note.finalName) == false,
                sourceWhole = sourceWhole,
                originFree = origin?.let { taken(it, note.originalName)?.not() ?: false },
            )
            val done = steps.any { step ->
                when (step) {
                    MovingStep.DROP -> discard(holder, entry.name)

                    MovingStep.PLACE -> placeFrom(entry.name, holder, dir, note.finalName).also {
                        if (it) touched += dir
                    }

                    MovingStep.RETURN -> origin != null && fs.movesByRename(holder, origin) &&
                        placeFrom(entry.name, holder, origin, note.originalName).also { if (it) touched += origin }

                    MovingStep.VISIBLE -> placeVisible(entry, holder, dir, note.finalName).also {
                        if (it) touched += dir
                    }
                }
            }
            if (!done) {
                left++
                logcat(LogPriority.WARN) { "Left $holderName/${entry.name}: nowhere to put it" }
            }
        }
        // Emptied just now, so it can go
        if (left == 0) removeHolder(dir, holder, holderName)
        return touched
    }

    /** Names [name] (in [holder]) [newName] and moves it up into [dir]. */
    private fun placeFrom(name: String, holder: String, dir: String, newName: String): Boolean {
        if (taken(dir, newName) != false) return false
        if (name != newName && !fs.rename(holder, name, newName)) return false
        return fs.moveInto(holder, newName, dir)
    }

    /** The last resort for a file in a moving folder: placed in [dir] under a free name based on [name]. */
    private fun placeVisible(entry: Node, holder: String, dir: String, name: String): Boolean {
        val taken = nodes(dir)?.map { it.name } ?: return false
        // A folder named like an archive, or the reverse, would hide it from the reader
        val base = when {
            entry.isDirectory -> name.removeSuffix(".cbz")
            entry.name.endsWith(".cbz", ignoreCase = true) && !name.endsWith(".cbz", ignoreCase = true) -> "$name.cbz"
            else -> name
        }
        val free = freeName(taken, base)
        val placed = placeFrom(entry.name, holder, dir, free)
        if (placed) logcat(LogPriority.WARN) { "Placed ${entry.name} as $free" }
        return placed
    }

    /** Deletes a moving folder holding nothing else: its note, then the folder only if nothing is left in it. */
    private fun removeHolder(dir: String, holder: String, holderName: String) {
        if (nodes(holder)?.any { it.name == NOTE } == true) fs.delete(holder, NOTE)
        if (nodes(holder)?.isEmpty() == true && fs.delete(dir, holderName)) {
            logcat(LogPriority.INFO) { "Removed the emptied $holderName" }
        }
    }

    /**
     * Deletes [name] in [dir] after renaming it an unfinished copy, so a delete cut short never leaves part of it under
     * a name a recovery would place. True when it is fully gone.
     */
    private fun discard(dir: String, name: String): Boolean {
        val taken = nodes(dir)?.map { it.name } ?: return false
        val hidden = freeName(taken, "$COPYING$name")
        if (!fs.rename(dir, name, hidden)) return false
        return fs.delete(dir, hidden).also {
            if (it) logcat(LogPriority.INFO) { "Dropped $name: its source is still at its origin" }
        }
    }

    /**
     * The 0.21.3.36 batch whose note [noteName] is in [dir]: each listed file still under its original name, as large
     * as it left, takes its final name when free, else goes back, else stays (logged). Returns the folders changed.
     */
    private suspend fun recoverBatch(dir: String, noteName: String): Set<String> {
        val text = readText(dir, noteName) ?: return emptySet()
        val note = BatchNote.decode(text)
        if (note == null) {
            // Written and read back before anything moved: one that isn't a note never had files moved under it
            if (fs.delete(dir, noteName)) logcat(LogPriority.INFO) { "Deleted $noteName: not a note" }
            return emptySet()
        }
        val present = nodes(dir)?.associateBy { it.name } ?: return emptySet()
        val origin = note.origin.takeIf { fs.list(it) is Listing.Listed }
        var names: Set<String>? = null
        var namesRead = false
        val touched = HashSet<String>()
        var decided = true
        note.entries.forEach { entry ->
            val node = present[entry.originalName] ?: return@forEach
            if (entry.size >= 0 && (node.isDirectory || node.size != entry.size)) {
                logcat(LogPriority.WARN) { "Left ${entry.originalName}: not the file that moved" }
                return@forEach
            }
            if (entry.size < 0) {
                if (!namesRead) {
                    names = chapterNames(dir)
                    namesRead = true
                }
                // The release didn't keep a moving folder off the series' own chapter names, nor size it
                if (names?.contains(collisionKey(entry.originalName)) != false) {
                    logcat(LogPriority.WARN) { "Left ${entry.originalName}: it may be the series' own download" }
                    return@forEach
                }
            }
            when {
                taken(dir, entry.finalName) == false && fs.rename(dir, entry.originalName, entry.finalName) -> {
                    touched += dir
                    logcat(LogPriority.INFO) { "Named ${entry.originalName} ${entry.finalName}" }
                }

                origin != null && taken(origin, entry.originalName) == false && fs.movesByRename(dir, origin) &&
                    fs.moveInto(dir, entry.originalName, origin) -> {
                    touched += dir
                    touched += origin
                    logcat(LogPriority.INFO) { "Returned ${entry.originalName}" }
                }

                taken(dir, entry.finalName) == null -> decided = false

                else -> logcat(LogPriority.WARN) { "Left ${entry.originalName}: nowhere to put it" }
            }
        }
        if (decided && fs.delete(dir, noteName)) logcat(LogPriority.INFO) { "Finished $noteName" }
        return touched
    }

    /**
     * A `.neiro-moved-` source [movedName] for [name]: deleted when a copy as large as it, all levels down, is at a
     * place its note names or back home under [name]; else renamed back (see [movedAction]).
     */
    private fun recoverMoved(dir: String, movedName: String, name: String): Boolean {
        val noteName = "$MOVED_NOTE$name"
        val noteText = if (nodes(dir)?.any { it.name == noteName } == true) readText(dir, noteName) else ""
        val places = buildList {
            add(MovedPlace(dir, name))
            noteText?.takeIf { it.isNotEmpty() }?.let(MovedNote::decode)?.let { addAll(it.places) }
        }
        val source = fs.identity(dir, movedName)
        // Each place: true when the copy there is whole, false when absent or not, null when it couldn't be read
        val found = places.map { place ->
            if (source == null) return@map null
            when (val listing = fs.list(place.folder)) {
                is Listing.Listed -> if (listing.nodes.none { it.name == place.name }) {
                    false
                } else {
                    fs.identity(place.folder, place.name)?.let { it == source }
                }

                Listing.Missing -> false

                Listing.Failed -> null
            }
        }
        val arrived = when {
            noteText == null -> null
            true in found -> true
            found.all { it == false } -> false
            else -> null
        }
        val changed = when (movedAction(arrived, taken(dir, name)?.not())) {
            LeftoverAction.DELETE -> fs.delete(dir, movedName).also {
                if (it) logcat(LogPriority.INFO) { "Deleted the moved $name: its copy is in place" }
            }

            LeftoverAction.RESTORE -> fs.rename(dir, movedName, name).also {
                if (it) logcat(LogPriority.WARN) { "Restored the moved $name: no whole copy found" }
            }

            LeftoverAction.LEAVE -> false
        }
        if (changed && nodes(dir)?.any { it.name == noteName } == true) fs.delete(dir, noteName)
        return changed
    }

    companion object {
        /** "<name> (2)", "<name> (3)", ... keeping a .cbz extension; [fileName] itself if free among [names]. */
        fun freeName(names: List<String>, fileName: String): String {
            val taken = names.mapTo(HashSet()) { it.lowercase() }
            if (fileName.lowercase() !in taken) return fileName
            val extension = fileName.substringAfterLast('.', "").takeIf { it.equals("cbz", ignoreCase = true) }
            val base = if (extension != null) fileName.substringBeforeLast('.') else fileName
            return generateSequence(2) { it + 1 }
                .map { n -> "$base ($n)" + (extension?.let { ".$it" }.orEmpty()) }
                .first { it.lowercase() !in taken }
        }
    }
}
