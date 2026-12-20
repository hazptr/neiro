package neiro.explorer

import neiro.downloads.FolderRef
import neiro.downloads.collisionKey
import neiro.migration.MoveKind
import neiro.migration.MoveProgress

/** A downloaded chapter of the series folder [ref], by its entry's [collisionKey]. */
data class ExplorerEntry(val ref: FolderRef, val key: String) {
    companion object {
        fun of(ref: FolderRef, file: String) = ExplorerEntry(ref, collisionKey(file))
    }
}

/** The entries [selections] name, each with its size (-1 while unknown). */
internal fun entriesOf(selections: List<ExplorerSelection>): Map<ExplorerEntry, Long> =
    selections.flatMap { selection ->
        selection.items.map { ExplorerEntry.of(selection.series.ref, it.file) to it.bytes }
    }.toMap()

/**
 * How far a delete is: each entry it was asked for is done once it was deleted or found not deleted, at most once each
 * way; entries it wasn't asked for don't count. The bytes freed are the deleted entries' sizes, known when every
 * entry's size is.
 */
class DeleteTally internal constructor(private val sizes: Map<ExplorerEntry, Long>) {

    constructor(selections: List<ExplorerSelection>) : this(entriesOf(selections))

    private val done = HashSet<ExplorerEntry>()
    private val gone = HashSet<ExplorerEntry>()
    private var bytes = 0L

    val total: Int get() = sizes.size

    /** Every entry's size is known, so [freed] is what the deleted entries took. */
    val sizeKnown: Boolean = sizes.values.all { it >= 0 }

    /** [entry] is gone ([gone]), or couldn't be deleted; once gone, it stays so. */
    @Synchronized
    fun marked(entry: ExplorerEntry, gone: Boolean) {
        val size = sizes[entry] ?: return
        done += entry
        if (gone && this.gone.add(entry)) bytes += size.coerceAtLeast(0)
    }

    /** The entries of [ref] not marked yet are done: nothing deleted them. */
    @Synchronized
    fun settle(ref: FolderRef) {
        sizes.keys.filter { it.ref == ref }.forEach { done += it }
    }

    @get:Synchronized
    val deleted: Int get() = gone.size

    /** The entries not deleted (so far: those not done yet count too). */
    @get:Synchronized
    val failed: Int get() = total - gone.size

    /** The bytes freed so far, -1 unless [sizeKnown]. */
    @get:Synchronized
    val freed: Long get() = if (sizeKnown) bytes else -1

    @Synchronized
    fun progress(): MoveProgress = MoveProgress(done.size, total, MoveKind.DELETE, freed)
}
