package neiro.downloads

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import logcat.LogPriority
import neiro.library.SeriesKey
import tachiyomi.core.common.util.system.logcat
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/** Where a download of a journal is once its entry is settled. */
internal enum class Outcome {
    /** Under its final name in the target folder. */
    PLACED,

    /** Under its own name in the origin folder. */
    ORIGIN,

    /** Under its in-flight name, kept, as its name was taken: never deleted, found by its name. */
    STRAY,

    /** Confirmed absent from both folders: something outside the move removed it. */
    GONE,

    /** Not known this time (a folder couldn't be read, a step failed); the journal stays for the next recovery. */
    UNKNOWN,
}

/** A folder taking part in a move: its [ref] and the [uri] it is at now. */
internal data class Place(val ref: FolderRef, val uri: String)

/**
 * A download to move: [original] in the origin folder, [final] in the target one, becoming [row] (null: the download of
 * the listed [chapter], by its url; null too: whose isn't known, or it is unclear, as [known] and [mayBe] say). [asRow]: what it
 * becomes instead when [final] is taken there. [copies]: names in the target that may hold this download already (an
 * earlier run's copy); one with the same bytes makes it done, in place.
 * [match]: a migrated row's download going onto its listed chapter, matched once placed.
 */
internal class MoveFile(
    val original: String,
    val final: String,
    val row: MovedRow?,
    val asRow: MoveFile? = null,
    val copies: List<String> = emptyList(),
    val match: MatchedRow? = null,
    val chapter: String? = null,
    val known: Known = Known.SAID,
    val mayBe: Set<SeriesKey> = emptySet(),
)

/** How many entries of a folder are moved or deleted side by side. */
private const val AT_ONCE = 4

/**
 * Runs [step] for each of [items], [AT_ONCE] side by side in [parallel]. Only a sibling's failure stops the others; a step
 * is never cut short.
 */
internal suspend fun <T> atOnce(items: List<T>, parallel: CoroutineContext = Dispatchers.IO, step: (T) -> Unit) {
    val next = AtomicInteger()
    coroutineScope {
        repeat(minOf(AT_ONCE, items.size)) {
            launch(parallel) {
                while (isActive) {
                    val k = next.getAndIncrement()
                    if (k >= items.size) break
                    step(items[k])
                }
            }
        }
    }
}

/** Each entry's outcome, and the entries placed whose original is still to delete ([pending]). */
internal class Settled(val outcomes: List<Outcome>, val pending: Set<Int>)

/**
 * A journal being worked on: in [target] (a uri) as [noteName], its origin at [origin] (null: not found now), through
 * [fs], its batch's view of the storage.
 */
internal class Open(
    val journal: MoveJournal,
    val noteName: String,
    val target: String,
    val origin: String?,
    var index: OpenJournal,
    val fs: MoveFs,
    /** Found by a recovery, not started by this process's move. */
    val recovered: Boolean = false,
    /** The origin folder was removed: its last file had moved. */
    val isOriginGone: Boolean = false,
)

/**
 * Moves downloads between folders through a journal, the one way any download file moves. A batch is planned from one
 * listing of each folder, its journal is indexed, written, synced and read back, then committed by a rename, and only
 * then are its files touched. Every download goes the same route, through a name only its journal makes:
 * `O/original → O/hidden → T/hidden → T/final` (a copy: `O/original → O/hidden`, copied to `T/hidden`, named
 * `T/final`, the hidden original deleted once the copy is compared whole; Copy keeps the original: copied to
 * `T/hidden`, named). Each entry is then settled from the disk by the same rules a recovery uses after the app stopped
 * part way, its row added once its file is placed, and the journal deleted only once every entry is settled.
 *
 * What a [recover] finds, and does:
 * - an index entry with no journal file of its id in its target (listed twice): nothing ran or all finished, it goes;
 *   its target folder gone: it goes, a sweep finds a journal that moved with its folder;
 * - a part (`.neiro-journalpart-`) that doesn't decode: never synced, so nothing moved under it; deleted with its entry;
 * - a part that decodes: its commit rename may be lost while later steps survived; settled as a journal;
 * - a committed journal: settled, rows, [move]'s resync, then journal and index entry deleted;
 * - a committed journal that doesn't decode: kept and logged, never deleted;
 * - a journal with entries not known this time ([Outcome.UNKNOWN]): kept, retried at every recover of either folder,
 *   its names taken for new batches;
 * - a journal with only cleanup left (an original not yet deleted): rows added, kept until the delete works;
 * - a journal with no index entry (app data cleared): indexed again as restored, then settled; its rows go only where
 *   the series has neither a row nor a record for them.
 *
 * A migration's batch carries its library change ([MigrationEnd]) in its index entry: made once the files are settled
 * and the rows added, in the transaction that clears it from the entry, by the move or by the recovery that settles the
 * journal after the app stopped. An index entry that goes without a journal settled (nothing ran) makes it too, with
 * nothing moved, so the migration the user started always ends with the library change.
 */
internal class DownloadMoves(
    private val fs: MoveFs,
    private val index: OpenJournals,
    private val rows: RowSink,
    private val ends: MigrationSink = MigrationSink { _, _, _, _ -> true },
    private val matches: MatchSink = MatchSink { _, _, _, _ -> true },
    private val locals: LocalSink = LocalSink { _, _, _ -> true },
    private val owners: OwnerSink = OwnerSink { _, _, _ -> },
    /** Returns once the sources are loaded, which needs the database: never called inside a transaction. */
    private val awaitSources: suspend () -> Unit = {},
    private val newId: () -> String = ::randomId,
    private val rowsEvery: Duration = 250.milliseconds,
    /** Where the entries' steps run, [AT_ONCE] entries side by side ([run]). */
    private val parallel: CoroutineContext = Dispatchers.IO,
) {

    /**
     * What [plan] decided: per file asked for, its entry's index, null when it can't go, or -1 in place already; [fs] the
     * batch's view of the storage, which the rest of the batch goes through.
     */
    internal class Plan(
        val mode: MoveMode,
        val origin: Place,
        val target: Place,
        val entries: List<MoveEntry>,
        val entryOf: List<Int?>,
        val fs: MoveFs,
        /** What the origin folder had. */
        val names: Set<String>,
    )

    /**
     * Moves (or, [keep], copies) [files] from [origin] into [target], the rows for [series]. Per file: its outcome, or
     * null when it couldn't go (nothing touched). [onEach] after each entry's steps, with how many are done of how many;
     * [resync] once the files are settled and the rows added, before the journal goes. [migration]: the library change
     * ending the migration, made once the files are settled (by the recovery when the app stops first). [local]: the
     * Local source entry ending a To Local batch, made the same way; nothing when no file went.
     */
    suspend fun move(
        origin: Place,
        target: Place,
        files: List<MoveFile>,
        keep: Boolean,
        reserved: Collection<String>,
        series: SeriesRef?,
        migration: MigrationEnd? = null,
        local: LocalEnd? = null,
        onEach: (Int, Int) -> Unit = { _, _ -> },
        resync: suspend () -> Unit = {},
    ): List<Outcome?> {
        val plan = plan(origin, target, files, keep, reserved)
        if (plan == null) {
            migration?.let { end(it, placed = 0, failed = files.size, recovered = false) }
            return files.map { null }
        }
        val result = plan.entryOf.map { if (it == IN_PLACE) Outcome.PLACED else null }.toMutableList()
        val end = migration?.copy(
            inPlace = result.count { it == Outcome.PLACED },
            notPlanned = plan.entryOf.count { it == null },
            planned = plan.entries.size,
        )
        val named = if (series == null) emptyList() else plan.owners(files, series)
        if (named.isNotEmpty()) owners.write(target.ref, named, emptyList())
        val open = if (plan.entries.isEmpty()) null else start(plan, series, end, local)
        if (open == null) {
            if (plan.entries.isEmpty()) end?.let { endUnmoved(it) }
            return result
        }
        run(open) { onEach(it, plan.entries.size) }
        val settled = finish(open, resync)
        plan.entryOf.forEachIndexed { i, entry -> if (entry != null && entry >= 0) result[i] = settled.outcomes[entry] }
        if (!keep) {
            val gone = files.indices.filter { result[it] == Outcome.PLACED && plan.entryOf[it] != IN_PLACE }
                .mapTo(HashSet()) { files[it].original }
            // An archive and a folder have one name, and within one folder another may have it now
            val still = plan.names - gone + named.filter { origin.ref == target.ref }.map { it.name }
            val names = still.mapTo(HashSet(), ::collisionKey)
            owners.write(origin.ref, emptyList(), gone.filter { collisionKey(it) !in names })
        }
        return result
    }

    /** Whose each of the [files] this plan brings to the target is, for [series]; one that is there already is known. */
    private fun Plan.owners(files: List<MoveFile>, series: SeriesRef): List<FileEntry> = files.indices.mapNotNull { i ->
        val entry =
            entryOf[i]?.takeIf { it >= 0 }?.let(entries::get)?.takeUnless { it.copied } ?: return@mapNotNull null
        val chapter = entry.row?.url ?: entry.match?.chapter ?: files[i].chapter
        val address = chapter?.let { ChapterAddress(series.sourceId, series.url, it) }
        FileEntry(entry.final, address, files[i].known, files[i].mayBe).takeIf {
            address != null || it.isUnclear ||
                it.mayBe.isNotEmpty()
        }
    }

    /**
     * The plan for [move]; null when a folder couldn't be listed or the target can't take new files. Call holding the
     * locks of both folders, until the batch is finished.
     */
    suspend fun plan(
        origin: Place,
        target: Place,
        files: List<MoveFile>,
        keep: Boolean,
        reserved: Collection<String>,
    ): Plan? {
        val fs = fs.batch()
        val same = fs.sameFolder(origin.uri, target.uri)
        val mode = when {
            keep -> MoveMode.COPY_KEEP
            same || fs.movesByRename(origin.uri, target.uri) -> MoveMode.MOVE
            else -> MoveMode.COPY
        }
        val targetNodes = (fs.list(target.uri) as? Listing.Listed)?.nodes ?: return null
        val originNodes = if (same) targetNodes else (fs.list(origin.uri) as? Listing.Listed)?.nodes ?: return null
        if (mode != MoveMode.MOVE && !fs.canCreate(target.uri)) {
            logcat(LogPriority.WARN) { "Not moving into ${target.ref}: no new files can be made there" }
            return null
        }
        val held = held(setOf(origin.ref, target.ref))
        val heldAtOrigin = held[origin.ref].orEmpty()
        val takenInTarget = targetNodes.mapTo(HashSet()) { collisionKey(it.name) }
        takenInTarget += held[target.ref].orEmpty()
        val reservedKeys = reserved.mapTo(HashSet(), ::collisionKey)
        val nodes = originNodes.associateBy { it.name }
        val entries = ArrayList<MoveEntry>()

        fun entry(file: MoveFile): MoveEntry? {
            val node = nodes[file.original] ?: return null
            val names = listOf(file.original, file.final)
            if (names.any { it.startsWith('.') || it.endsWith(TMP_SUFFIX) }) return null
            if (collisionKey(file.original) in heldAtOrigin) return null
            val key = collisionKey(file.final)
            if (key in takenInTarget || (file.row != null && key in reservedKeys)) return null
            val supported = when (mode) {
                MoveMode.MOVE -> node.canRename
                MoveMode.COPY -> node.canRename && node.canDelete
                MoveMode.COPY_KEEP -> true
            }
            if (!supported) return null
            val identity = when {
                mode == MoveMode.MOVE -> Identity(if (node.isDirectory) -1 else node.size)

                // A file's size is in the listing; a folder's files are counted
                !node.isDirectory -> Identity(node.size.takeIf { it >= 0 } ?: return null)

                else -> fs.identity(origin.uri, file.original) ?: return null
            }
            takenInTarget += key
            return MoveEntry(
                file.original,
                file.final,
                identity.size,
                identity.files,
                identity.bytes,
                file.row,
                match = file.match,
            )
        }

        val targetByKey = targetNodes.associateBy { collisionKey(it.name) }
        val claimed = HashSet<String>()

        // The download is there already when a name it may have been copied to holds the same bytes, compared in full
        // as before deleting an original (C3): a different download of the same name and size stays its own. Returns
        // the copy's name.
        fun alreadyIn(file: MoveFile): String? {
            val node = nodes[file.original] ?: return null
            if (file.original.startsWith('.') || file.original.endsWith(TMP_SUFFIX)) return null
            if (collisionKey(file.original) in heldAtOrigin) return null
            return file.copies.firstNotNullOfOrNull { name ->
                val key = collisionKey(name)
                val copy = targetByKey[key] ?: return@firstNotNullOfOrNull null
                if (key in claimed || key in held[target.ref].orEmpty()) return@firstNotNullOfOrNull null
                if (same && key == collisionKey(file.original)) return@firstNotNullOfOrNull null
                if (copy.name.startsWith('.') || copy.isDirectory != node.isDirectory) return@firstNotNullOfOrNull null
                if (!node.isDirectory && copy.size != node.size) return@firstNotNullOfOrNull null
                val equal = try {
                    fs.sameContent(origin.uri, file.original, target.uri, copy.name)
                } catch (e: Exception) {
                    logcat(LogPriority.WARN, e) { "Couldn't compare ${file.original} with ${copy.name}" }
                    false
                }
                if (equal) claimed += key
                copy.name.takeIf { equal }
            }
        }

        // Moving, the original of a download copied before goes: by the copy route's last steps, through the journal
        fun originalOf(file: MoveFile, copy: String): MoveEntry? {
            val node = nodes.getValue(file.original)
            if (!node.canRename || !node.canDelete) return null
            val identity = if (node.isDirectory) {
                fs.identity(origin.uri, file.original) ?: return null
            } else {
                Identity(node.size.takeIf { it >= 0 } ?: return null)
            }
            return MoveEntry(file.original, copy, identity.size, identity.files, identity.bytes, copied = true)
        }

        val entryOf = files.map { file ->
            if (same && file.original == file.final) return@map IN_PLACE
            val copy = alreadyIn(file)
            val entry = when {
                copy == null -> entry(file) ?: file.asRow?.let(::entry)
                mode == MoveMode.COPY_KEEP -> return@map IN_PLACE
                else -> originalOf(file, copy)
            } ?: return@map null
            entries += entry
            entries.size - 1
        }
        return Plan(mode, origin, target, entries, entryOf, fs, nodes.keys)
    }

    /**
     * Indexes [plan]'s journal, writes it synced, reads it back and commits it by a rename; null when any of that
     * failed, with nothing moved and the [migration] ended, by the recovery when it couldn't be now.
     */
    suspend fun start(
        plan: Plan,
        series: SeriesRef?,
        migration: MigrationEnd? = null,
        local: LocalEnd? = null,
    ): Open? {
        val fs = plan.fs
        val id = newId()
        val entry = OpenJournal(id, plan.origin.ref, plan.target.ref, migration = migration, local = local)
        if (!putWithMarks(entry)) {
            migration?.let { endUnmoved(it) }
            return null
        }
        val journal = MoveJournal(id, plan.mode.value, plan.origin.ref, plan.target.ref, series, plan.entries)
        val target = plan.target.uri
        val part = "$JOURNAL_PART_PREFIX$id"
        val name = "$JOURNAL_PREFIX$id"
        val text = journal.encode()
        val committed = try {
            fs.writeSynced(target, part, text) && fs.read(target, part) == text && fs.rename(target, part, name)
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Couldn't write the journal $id" }
            false
        }
        if (committed) return Open(journal, name, target, plan.origin.uri, entry, fs)
        // Nothing moved under it; what is left of it is cleared now or by the next recovery
        val cleared = try {
            fs.delete(target, part) || fs.probe(target, part) == false
        } catch (e: Exception) {
            false
        }
        // Together: a recovery of what is left must not make the library change again
        val rest = entry.copy(migration = null, local = null)
        val isEnded = when {
            migration != null ->
                endIndexed(rest, migration, migration.inPlace, migration.notPlaced, recovered = false)

            local != null && !cleared -> index.put(rest)

            else -> true
        }
        if (cleared && isEnded) index.remove(id)
        logcat(LogPriority.WARN) { "Couldn't commit the journal $id in ${plan.target.ref}: nothing moved" }
        return null
    }

    /**
     * Does each entry's steps, stopping an entry at its first failure; [onEach] with how many entries are done. In one
     * folder see [renameInPlace]. Elsewhere (§18) [AT_ONCE] entries go side by side, each through its steps in order:
     * every provider call makes the storage rescan its media index, which it does for several calls at once about as
     * fast as for one. Entries never share a name: each has its own hidden name and a final name the plan gave no other
     * entry and no file.
     */
    suspend fun run(open: Open, onEach: (Int) -> Unit = {}) {
        val journal = open.journal
        val mode = checkNotNull(journal.moveMode)
        if (mode == MoveMode.MOVE && open.fs.sameFolder(checkNotNull(open.origin), open.target)) {
            return renameInPlace(open, onEach)
        }
        val began = TimeSource.Monotonic.markNow()
        val done = AtomicInteger()
        atOnce(journal.entries.indices.toList(), parallel) { k ->
            moveOne(open, mode, k)
            synchronized(done) { onEach(done.incrementAndGet()) }
        }
        logcat(LogPriority.INFO) {
            "Journal ${journal.id}: ${journal.entries.size} entries run in ${began.elapsedNow()}"
        }
    }

    /** Entry [k]'s steps, in order, up to the first that fails ([run]). */
    private fun moveOne(open: Open, mode: MoveMode, k: Int) {
        val fs = open.fs
        val entry = open.journal.entries[k]
        val target = open.target
        val origin = checkNotNull(open.origin)
        val hidden = inFlightName(open.journal.id, k)
        try {
            // Its copy is in the target already: hidden, then deleted by the settle once compared (C3)
            if (entry.copied) {
                fs.rename(origin, entry.original, hidden)
                return
            }
            when (mode) {
                MoveMode.MOVE -> if (fs.rename(origin, entry.original, hidden) && fs.moveInto(origin, hidden, target)) {
                    fs.rename(target, hidden, entry.final)
                }

                MoveMode.COPY -> {
                    if (fs.rename(origin, entry.original, hidden) && fs.copy(origin, hidden, target, hidden)) {
                        fs.rename(target, hidden, entry.final)
                    }
                }

                MoveMode.COPY_KEEP -> {
                    if (fs.copy(origin, entry.original, target, hidden)) fs.rename(target, hidden, entry.final)
                }
            }
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Moving ${entry.original} stopped" }
        }
    }

    /**
     * One folder (§17): each entry is one rename to its final name, [AT_ONCE] of them at a time (the storage
     * rescans its media index on every rename, and does several at once about as fast as one; the plan gave every
     * entry a final name no file or other entry has, so they never touch each other's names). The rows of the entries
     * renamed so far are added (or merged) every [rowsEvery], in the transaction that marks them done: the database
     * lags the folder by at most that much, and a stop in between is the recovery's.
     */
    private suspend fun renameInPlace(open: Open, onEach: (Int) -> Unit) {
        val journal = open.journal
        val began = TimeSource.Monotonic.markNow()
        var adding = Duration.ZERO
        val renamed = ArrayList<Int>()
        var added = TimeSource.Monotonic.markNow()
        suspend fun addRenamed() {
            val start = TimeSource.Monotonic.markNow()
            addRows(open, renamed.toList())
            renamed.clear()
            adding += start.elapsedNow()
            added = TimeSource.Monotonic.markNow()
        }
        journal.entries.indices.chunked(AT_ONCE).forEach { chunk ->
            val placed = coroutineScope {
                chunk.map { k ->
                    async(parallel) { k.takeIf { renameOne(open, k) } }
                }.awaitAll()
            }
            // The rename's resulting name was checked: those entries are placed
            renamed += placed.filterNotNull()
            if (renamed.isNotEmpty() && added.elapsedNow() >= rowsEvery) addRenamed()
            onEach(chunk.last() + 1)
        }
        if (renamed.isNotEmpty()) addRenamed()
        logcat(LogPriority.INFO) {
            "Journal ${journal.id}: ${journal.entries.size} renamed in place in ${began.elapsedNow()}, rows $adding"
        }
    }

    /** Entry [k] of a move in one folder, renamed to its final name ([renameInPlace]); whether it is there now. */
    private fun renameOne(open: Open, k: Int): Boolean {
        val entry = open.journal.entries[k]
        return try {
            // Its copy is in the folder already: hidden, then deleted by the settle once compared (C3)
            if (entry.copied) {
                open.fs.rename(open.target, entry.original, inFlightName(open.journal.id, k))
                false
            } else {
                open.fs.rename(open.target, entry.original, entry.final)
            }
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "Moving ${entry.original} stopped" }
            false
        }
    }

    /**
     * Settles [open]'s entries, adds the rows of the placed ones, calls [resync], then deletes the journal and its
     * index entry once every entry is settled with nothing left to clean up.
     */
    suspend fun finish(open: Open, resync: suspend () -> Unit = {}): Settled {
        val settled = settle(open)
        val rowsAdded = addRows(open, settled.outcomes.indices.filter { settled.outcomes[it] == Outcome.PLACED })
        resync()
        val ended = endMigration(open, settled) && endLocal(open, settled)
        val done = rowsAdded && ended && settled.pending.isEmpty() && Outcome.UNKNOWN !in settled.outcomes
        if (!done) {
            logcat(LogPriority.WARN) {
                "Journal ${open.journal.id} stays open: ${settled.outcomes.count { it == Outcome.UNKNOWN }} unknown, " +
                    "${settled.pending.size} to clean up, rows ${if (rowsAdded) "added" else "not added"}" +
                    if (ended) "" else ", migration or Local entry not ended"
            }
            return settled
        }
        val deleted = try {
            open.fs.delete(open.target, open.noteName)
        } catch (e: Exception) {
            false
        }
        if (deleted) index.remove(open.journal.id)
        logcat(LogPriority.INFO) {
            "Journal ${open.journal.id}: " +
                Outcome.entries.joinToString { o -> "${settled.outcomes.count { it == o }} $o" }
        }
        return settled
    }

    /** Each entry's outcome from the disk, finishing or undoing what the steps left. */
    fun settle(open: Open): Settled = Pass(open).settle()

    /**
     * Makes the library change of [open]'s migration, once, as its files are settled now: the downloads not placed stay
     * with the old entry. True when done or when there is none.
     */
    private suspend fun endMigration(open: Open, settled: Settled): Boolean {
        val end = open.index.migration ?: return true
        val placed = end.inPlace + settled.outcomes.count { it == Outcome.PLACED }
        val failed = end.notPlanned + settled.outcomes.count { it != Outcome.PLACED }
        val updated = open.index.copy(migration = null)
        if (!endIndexed(updated, end, placed, failed, open.recovered)) return false
        open.index = updated
        return true
    }

    /**
     * Makes the Local source entry of [open]'s To Local batch once its files are settled, then clears it from the index
     * entry; it can be made again, so the two needn't be one transaction. True when done or when there is none.
     */
    private suspend fun endLocal(open: Open, settled: Settled): Boolean {
        val end = open.index.local ?: return true
        val placed = settled.outcomes.indices.filter { settled.outcomes[it] == Outcome.PLACED }
            .map { open.journal.entries[it].final }
        val made = try {
            locals.end(end, placed, open.recovered)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Couldn't make the Local entry of journal ${open.journal.id}" }
            false
        }
        if (!made) return false
        val updated = open.index.copy(local = null)
        if (!index.put(updated)) return false
        open.index = updated
        return true
    }

    /** Writes [entry], and with it what its migration has written before the files ([MigrationRunning]). */
    private suspend fun putWithMarks(entry: OpenJournal): Boolean {
        val run = entry.migration?.run ?: return index.put(entry)
        run.isWritten = try {
            index.putAfter(entry) {
                run.write()
                true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Couldn't begin the migration of journal ${entry.id}" }
            false
        }
        return run.isWritten
    }

    /** Makes [end]'s library change and writes [entry] (its index entry without it) in one transaction. */
    private suspend fun endIndexed(
        entry: OpenJournal,
        end: MigrationEnd,
        placed: Int,
        failed: Int,
        recovered: Boolean,
    ): Boolean = try {
        index.putAfter(entry) { ends.end(end, placed, failed, recovered) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        logcat(LogPriority.ERROR, e) { "Couldn't end the migration of journal ${entry.id}" }
        end.run?.failure = e
        false
    }

    /** Makes the library change of a migration whose batch has no journal, nothing moved. */
    private suspend fun endUnmoved(end: MigrationEnd) =
        end(end, placed = end.inPlace, failed = end.notPlaced, recovered = false)

    /** Its downloads that aren't in the target when nothing is moved. */
    private val MigrationEnd.notPlaced: Int get() = notPlanned + planned

    /** Makes the library change of a migration whose batch has no journal. */
    private suspend fun end(end: MigrationEnd, placed: Int, failed: Int, recovered: Boolean) {
        try {
            ends.end(end, placed, failed, recovered)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Couldn't end the migration of ${end.current}" }
        }
    }

    /**
     * Removes the index entry [entry], whose journal never moved anything (it isn't there, or was never written whole),
     * after making its migration's library change with nothing moved.
     */
    private suspend fun drop(entry: OpenJournal) {
        val end = entry.migration
        if (end != null) {
            if (!endIndexed(entry.copy(migration = null), end, end.inPlace, end.notPlaced, recovered = true)) return
        }
        index.remove(entry.id)
    }

    /** Adds the rows of [open]'s entries [placed] and merges their matches, each once. */
    private suspend fun addRows(open: Open, placed: List<Int>): Boolean {
        val series = open.journal.series ?: return true
        val entries = open.journal.entries
        val due = placed.filter { k ->
            (entries[k].row != null || entries[k].match != null) && k !in open.index.rowsAdded
        }
        if (due.isEmpty()) return true
        val updated = open.index.copy(rowsAdded = open.index.rowsAdded + due)
        val restored = open.index.restored
        // Only the rows of a restored one ask for their source, and in the transaction it is too late to wait for it
        if (restored) awaitSources()
        // The rows and the entries that say they are done, together: a settle run again never does one twice
        val added = try {
            index.putAfter(updated) {
                val newRows = due.mapNotNull { entries[it].row }
                val matched = due.mapNotNull { k -> entries[k].match?.let { MatchedFile(it, entries[k].final) } }
                (newRows.isEmpty() || rows.add(series, open.target, newRows, restored)) &&
                    (matched.isEmpty() || matches.match(series, open.target, matched, restored))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e) { "Couldn't add the rows of journal ${open.journal.id}" }
            false
        }
        if (!added) return false
        open.index = updated
        return true
    }

    /**
     * Settles every journal in [folders] (with that folder as its target), and those the index has with either folder
     * of theirs among [folders] or [also] (folders not found now). Call holding the locks of all of them and of their
     * [partners]. [resync] after a journal's files are settled and its rows added. Returns how many journals were found
     * in [folders].
     */
    suspend fun recover(
        folders: List<Place>,
        also: Collection<FolderRef> = emptyList(),
        resync: suspend (MoveJournal) -> Unit = {},
    ): Int {
        val indexed = index.all() ?: run {
            logcat(LogPriority.ERROR) { "The open journals' index couldn't be read; recovery waits" }
            return 0
        }
        val refs = folders.mapTo(HashSet()) { it.ref }
        refs += also
        val found = LinkedHashMap<String, Pair<Place, String>>()
        folders.forEach { place ->
            val nodes = (fs.list(place.uri) as? Listing.Listed)?.nodes ?: return@forEach
            nodes.forEach { node ->
                journalId(node.name)?.let { id -> found.merge(id, place to node.name, ::committed) }
            }
        }
        found.forEach { (id, at) ->
            recoverJournal(id, at.first, at.second, indexed.firstOrNull { it.id == id }, resync)
        }
        indexed.filter { it.id !in found && (it.target in refs || it.origin in refs) }.forEach { entry ->
            val target = when (val at = fs.folder(entry.target)) {
                // Its folder is gone, and the journal in it: if it moved elsewhere, a sweep finds it there
                FolderAt.Missing -> {
                    drop(entry)
                    return@forEach
                }

                FolderAt.Failed -> return@forEach

                is FolderAt.At -> at.uri
            }
            val names = journalNames(target, entry.id) ?: return@forEach
            if (names.isEmpty()) {
                // Nothing ran, or it all finished before the index entry went (its migration ended before that)
                if (journalNames(target, entry.id)?.isEmpty() == true) drop(entry)
                return@forEach
            }
            recoverJournal(entry.id, Place(entry.target, target), names.reduce(::committed), entry, resync)
        }
        return found.size
    }

    /** The other folders the open journals of [refs] use, whose locks a [recover] of [refs] needs too. */
    suspend fun partners(refs: Collection<FolderRef>): Set<FolderRef> = index.all().orEmpty()
        .filter { it.target in refs || it.origin in refs }
        .flatMapTo(HashSet()) { listOf(it.origin, it.target) }
        .minus(refs.toSet())

    /** The open journals, for a startup sweep. */
    suspend fun openJournals(): List<OpenJournal> = index.all().orEmpty()

    /** The open journals; null when the index can't be read. */
    suspend fun openJournalsOrNull(): List<OpenJournal>? = index.all()

    /** After a rename of a folder: the index follows it. */
    suspend fun renamed(rename: (FolderRef) -> FolderRef) {
        index.all()?.forEach { entry ->
            val moved = entry.copy(origin = rename(entry.origin), target = rename(entry.target))
            if (moved != entry) index.put(moved)
        }
    }

    private suspend fun recoverJournal(
        id: String,
        place: Place,
        noteName: String,
        entry: OpenJournal?,
        resync: suspend (MoveJournal) -> Unit,
    ) {
        val text = try {
            fs.read(place.uri, noteName)
        } catch (e: Exception) {
            null
        } ?: return
        val journal = MoveJournal.decode(text)?.takeIf { it.id == id }
        if (journal == null) {
            if (noteName.startsWith(JOURNAL_PART_PREFIX)) {
                // Written whole and synced before anything moved: one that isn't, never had anything move under it
                if (fs.delete(place.uri, noteName)) entry?.let { drop(it) } ?: index.remove(id)
                logcat(LogPriority.INFO) { "Deleted the unfinished journal $noteName in ${place.ref}" }
            } else {
                logcat(LogPriority.ERROR) { "Kept the unreadable journal $noteName in ${place.ref}" }
            }
            return
        }
        val indexed = entry?.copy(target = place.ref)
            ?: OpenJournal(id, journal.origin, place.ref, restored = true)
        if (indexed != entry && !index.put(indexed)) return
        val origin = fs.folder(indexed.origin)
        val uri = (origin as? FolderAt.At)?.uri
        val isGone = origin == FolderAt.Missing
        val open = Open(journal, noteName, place.uri, uri, indexed, fs.batch(), recovered = true, isGone)
        logcat(LogPriority.INFO) { "Recovering journal $id in ${place.ref}" }
        finish(open) { resync(journal) }
    }

    /** The journal files of [id] in [folder]; null when it couldn't be listed. */
    private fun journalNames(folder: String, id: String): List<String>? =
        (fs.list(folder) as? Listing.Listed)?.nodes?.map { it.name }?.filter { journalId(it) == id }

    /**
     * The keys open journals of [refs] hold: in their target folder the final names, in their origin folder the
     * original names, which a new batch must leave alone.
     */
    private suspend fun held(refs: Set<FolderRef>): Map<FolderRef, Set<String>> {
        val held = HashMap<FolderRef, MutableSet<String>>()
        index.all().orEmpty().filter { it.target in refs || it.origin in refs }.forEach { entry ->
            val target = (fs.folder(entry.target) as? FolderAt.At)?.uri ?: return@forEach
            val names = journalNames(target, entry.id) ?: return@forEach
            val journal = names.firstNotNullOfOrNull { name -> fs.read(target, name)?.let(MoveJournal::decode) }
                ?: return@forEach
            journal.entries.forEach {
                held.getOrPut(entry.target) { HashSet() } += collisionKey(it.final)
                held.getOrPut(entry.origin) { HashSet() } += collisionKey(it.original)
            }
        }
        return held
    }

    /** One settle: the two folders listed once (retried once), entries decided in order, the listings kept current. */
    private inner class Pass(open: Open) {
        private val fs = open.fs
        private val journal = open.journal
        private val mode = checkNotNull(journal.moveMode)
        private val t = open.target
        private val o = open.origin
        private val same = o != null && fs.sameFolder(o, t)
        private val tMap = listed(t)
        private val oMap = if (same) tMap else o?.let(::listed)
        private val isOriginGone = open.isOriginGone

        /** Second listings, taken only to confirm an absence where the provider can't be asked for one name. */
        private val relisted = HashMap<String, Set<String>?>()
        fun settle(): Settled {
            val pending = HashSet<Int>()
            val outcomes = journal.entries.mapIndexed { k, entry ->
                val (outcome, cleanup) = try {
                    entry(k, entry)
                } catch (e: Exception) {
                    logcat(LogPriority.WARN, e) { "Couldn't settle ${entry.original}" }
                    Outcome.UNKNOWN to false
                }
                if (cleanup) pending += k
                outcome
            }
            return Settled(outcomes, pending)
        }

        private fun entry(k: Int, e: MoveEntry): Pair<Outcome, Boolean> {
            val tm = tMap ?: return Outcome.UNKNOWN to false
            val om = oMap ?: run {
                val isPlaced = isOriginGone && tm[e.final]?.let { matches(t, it, e) } == true
                return (if (isPlaced) Outcome.PLACED else Outcome.UNKNOWN) to false
            }
            val origin = checkNotNull(o)
            val hidden = inFlightName(journal.id, k)
            val inT = tm.keys.firstOrNull { isInFlightName(it, journal.id, k) }
            val inO = if (same) null else om.keys.firstOrNull { isInFlightName(it, journal.id, k) }
            // The copy route's last steps, whatever the batch's mode; in a shared folder its hidden name is there
            if (e.copied) return copy(e, tm, om, origin, null, if (same) inT else inO, hidden)
            return when (mode) {
                MoveMode.MOVE -> if (same) {
                    moveHere(e, tm, inT, hidden) to false
                } else {
                    move(e, tm, om, origin, inT, inO, hidden) to false
                }

                MoveMode.COPY -> copy(e, tm, om, origin, inT, inO, hidden)

                MoveMode.COPY_KEEP -> keep(e, tm, om, origin, inT, hidden) to false
            }
        }

        private fun move(
            e: MoveEntry,
            tm: MutableMap<String, Node>,
            om: MutableMap<String, Node>,
            origin: String,
            inT: String?,
            inO: String?,
            hidden: String,
        ): Outcome = when {
            inO != null && inT != null -> {
                logcat(LogPriority.WARN) { "Left $inT in the target of ${journal.id}: half moved, kept" }
                back(om, origin, inO, e.original)
            }

            inT != null -> forward(tm, inT, e.final)

            inO != null -> back(om, origin, inO, e.original)

            e.final in tm -> if (e.row == null && e.original in om) Outcome.ORIGIN else Outcome.PLACED

            e.original in om -> Outcome.ORIGIN

            else -> variants(e, tm, om, origin, hidden) ?: gone(e, tm, om, origin, hidden)
        }

        private fun moveHere(e: MoveEntry, tm: MutableMap<String, Node>, inT: String?, hidden: String): Outcome = when {
            inT != null -> when {
                rename(tm, t, inT, e.final) -> Outcome.PLACED
                taken(tm, t, e.final) != true -> Outcome.UNKNOWN
                rename(tm, t, inT, e.original) -> Outcome.ORIGIN
                taken(tm, t, e.original) == true -> stray(inT)
                else -> Outcome.UNKNOWN
            }

            e.final in tm -> if (e.row == null && e.original in tm) Outcome.ORIGIN else Outcome.PLACED

            e.original in tm -> Outcome.ORIGIN

            else -> variants(e, tm, tm, t, hidden) ?: gone(e, tm, tm, t, hidden)
        }

        private fun copy(
            e: MoveEntry,
            tm: MutableMap<String, Node>,
            om: MutableMap<String, Node>,
            origin: String,
            inT: String?,
            inO: String?,
            hidden: String,
        ): Pair<Outcome, Boolean> {
            if (inO != null && inT != null) {
                return when (whole(origin, inO, e)) {
                    // The copy goes while the whole original is there, then the original takes its name again
                    true -> if (delete(tm, t, inT)) back(om, origin, inO, e.original) else Outcome.UNKNOWN

                    false -> stray(inO)

                    null -> Outcome.UNKNOWN
                } to false
            }
            if (inT != null) {
                return when (whole(t, inT, e)) {
                    true -> forward(tm, inT, e.final)
                    false -> stray(inT)
                    null -> Outcome.UNKNOWN
                } to false
            }
            if (inO != null && e.final in tm) {
                return when (whole(origin, inO, e)) {
                    true -> if (fs.sameContent(t, e.final, origin, inO)) {
                        dropOrigin(om, origin, inO)
                    } else {
                        logcat(LogPriority.WARN) { "${e.final} isn't the copy of ${e.original}: kept both" }
                        back(om, origin, inO, e.original) to false
                    }

                    // Partly deleted: the delete starts only after the compare, so the copy is the download
                    false -> when (whole(t, e.final, e)) {
                        true -> dropOrigin(om, origin, inO)
                        false -> stray(inO) to false
                        null -> Outcome.UNKNOWN to false
                    }

                    null -> Outcome.UNKNOWN to false
                }
            }
            if (inO != null) {
                return when (whole(origin, inO, e)) {
                    true -> back(om, origin, inO, e.original)
                    false -> stray(inO)
                    null -> Outcome.UNKNOWN
                } to false
            }
            // Not hidden: the original never left, whatever the target holds (a copied entry's copy is there from the start)
            if (e.original in om) return Outcome.ORIGIN to false
            if (e.final in tm) return copied(e, tm, om, origin, hidden) to false
            return (variants(e, tm, om, origin, hidden) ?: gone(e, tm, om, origin, hidden)) to false
        }

        private fun keep(
            e: MoveEntry,
            tm: MutableMap<String, Node>,
            om: MutableMap<String, Node>,
            origin: String,
            inT: String?,
            hidden: String,
        ): Outcome {
            if (inT != null) {
                val originWhole = if (e.original in om) whole(origin, e.original, e) else false
                return when (originWhole) {
                    true -> if (delete(tm, t, inT)) Outcome.ORIGIN else Outcome.UNKNOWN

                    null -> Outcome.UNKNOWN

                    false -> when (whole(t, inT, e)) {
                        true -> forward(tm, inT, e.final)
                        false -> stray(inT)
                        null -> Outcome.UNKNOWN
                    }
                }
            }
            if (e.final in tm) return copied(e, tm, om, origin, hidden)
            if (e.original in om) return Outcome.ORIGIN
            return variants(e, tm, null, origin, hidden) ?: gone(e, tm, om, origin, hidden)
        }

        /** A copy mode's file under its final name and no in-flight name: placed when it is the copy. */
        private fun copied(
            e: MoveEntry,
            tm: MutableMap<String, Node>,
            om: MutableMap<String, Node>,
            origin: String,
            hidden: String,
        ): Outcome = when (whole(t, e.final, e)) {
            true -> Outcome.PLACED

            null -> Outcome.UNKNOWN

            false -> when {
                e.original in om -> Outcome.ORIGIN
                e.row != null -> Outcome.PLACED
                absent(origin, om, e.original) && absent(origin, om, hidden) -> Outcome.GONE
                else -> Outcome.UNKNOWN
            }
        }

        private fun dropOrigin(om: MutableMap<String, Node>, origin: String, name: String): Pair<Outcome, Boolean> {
            val deleted = delete(om, origin, name)
            if (!deleted) logcat(LogPriority.WARN) { "Couldn't delete the moved original $name yet" }
            return Outcome.PLACED to !deleted
        }

        private fun forward(tm: MutableMap<String, Node>, name: String, final: String): Outcome = when {
            rename(tm, t, name, final) -> Outcome.PLACED
            taken(tm, t, final) == true -> stray(name)
            else -> Outcome.UNKNOWN
        }

        private fun back(om: MutableMap<String, Node>, origin: String, name: String, original: String): Outcome = when {
            rename(om, origin, name, original) -> Outcome.ORIGIN
            taken(om, origin, original) == true -> stray(name)
            else -> Outcome.UNKNOWN
        }

        private fun stray(name: String): Outcome {
            logcat(LogPriority.WARN) { "Kept $name of journal ${journal.id}: its name is taken" }
            return Outcome.STRAY
        }

        /** A provider's deduped final or original name: taken back, or hidden again as a stray. */
        private fun variants(
            e: MoveEntry,
            tm: MutableMap<String, Node>,
            om: MutableMap<String, Node>?,
            origin: String,
            hidden: String,
        ): Outcome? {
            tm.keys.firstOrNull { isDedupedName(it, e.final) && matches(t, tm.getValue(it), e) }?.let { variant ->
                if (rename(tm, t, variant, e.final)) return Outcome.PLACED
                rename(tm, t, variant, hidden)
                return stray(variant)
            }
            if (om == null || mode == MoveMode.COPY_KEEP) return null
            om.keys.firstOrNull {
                isDedupedName(it, e.original) && matches(origin, om.getValue(it), e)
            }?.let { variant ->
                if (rename(om, origin, variant, e.original)) return Outcome.ORIGIN
                rename(om, origin, variant, hidden)
                return stray(variant)
            }
            return null
        }

        private fun gone(
            e: MoveEntry,
            tm: MutableMap<String, Node>,
            om: MutableMap<String, Node>,
            origin: String,
            hidden: String,
        ): Outcome {
            val confirmed = absent(origin, om, e.original) && absent(t, tm, e.final) && absent(t, tm, hidden) &&
                (same || absent(origin, om, hidden))
            if (!confirmed) return Outcome.UNKNOWN
            logcat(LogPriority.WARN) { "${e.original} of journal ${journal.id} is gone" }
            return Outcome.GONE
        }

        /**
         * Whether [name] is absent from [folder]: not in its listing, and the provider says so for that name, or where it
         * can't be asked, a second whole listing agrees.
         */
        private fun absent(folder: String, map: Map<String, Node>, name: String): Boolean {
            if (name in map) return false
            return when (fs.probe(folder, name)) {
                false -> true

                true -> false

                null -> relisted.getOrPut(folder) {
                    (fs.list(folder) as? Listing.Listed)?.nodes?.mapTo(HashSet()) { it.name }
                }?.let { name !in it } == true
            }
        }

        /** Whether [folder] has [name] ignoring case; null when that couldn't be told. */
        private fun taken(map: Map<String, Node>, folder: String, name: String): Boolean? {
            if (map.keys.any { it.equals(name, ignoreCase = true) }) return true
            return fs.probe(folder, name)
        }

        /** Whether [name] in [folder] is [e]'s download whole; null when that couldn't be read. */
        private fun whole(folder: String, name: String, e: MoveEntry): Boolean? {
            val expected = e.identity ?: return null
            return fs.identity(folder, name)?.let { it == expected }
        }

        private fun matches(folder: String, node: Node, e: MoveEntry): Boolean = when {
            mode == MoveMode.MOVE -> e.size < 0 || (!node.isDirectory && node.size == e.size)
            else -> whole(folder, node.name, e) == true
        }

        private fun rename(map: MutableMap<String, Node>, folder: String, name: String, newName: String): Boolean {
            val done = try {
                fs.rename(folder, name, newName)
            } catch (e: Exception) {
                logcat(LogPriority.WARN, e) { "Couldn't rename $name to $newName" }
                false
            }
            if (done) map.remove(name)?.let { map[newName] = Node(newName, it.isDirectory, it.size) }
            return done
        }

        private fun delete(map: MutableMap<String, Node>, folder: String, name: String): Boolean {
            val done = try {
                fs.delete(folder, name)
            } catch (e: Exception) {
                logcat(LogPriority.WARN, e) { "Couldn't delete $name" }
                false
            }
            if (done) map.remove(name)
            return done
        }

        private fun listed(folder: String): MutableMap<String, Node>? {
            repeat(2) {
                val listing = try {
                    fs.list(folder)
                } catch (e: Exception) {
                    Listing.Failed
                }
                if (listing is Listing.Listed) return listing.nodes.associateByTo(HashMap()) { it.name }
                if (listing == Listing.Missing) return null
            }
            return null
        }
    }

    companion object {
        /** In [Plan.entryOf]: a file in a folder both entries share, already under its final name. */
        const val IN_PLACE = -1

        private const val TMP_SUFFIX = "_tmp"

        /** The journal id in a journal file's name, committed or not. */
        fun journalId(name: String): String? = when {
            name.startsWith(JOURNAL_PART_PREFIX) -> name.removePrefix(JOURNAL_PART_PREFIX)
            name.startsWith(JOURNAL_PREFIX) -> name.removePrefix(JOURNAL_PREFIX)
            else -> null
        }?.takeIf { it.isNotEmpty() }

        /** Of a part and a committed journal of one id, the committed one. */
        private fun committed(a: Pair<Place, String>, b: Pair<Place, String>) =
            if (b.second.startsWith(JOURNAL_PREFIX)) b else a

        private fun committed(a: String, b: String) = if (b.startsWith(JOURNAL_PREFIX)) b else a

        private fun randomId(): String = buildString { repeat(16) { append("0123456789abcdef"[Random.nextInt(16)]) } }
    }
}
