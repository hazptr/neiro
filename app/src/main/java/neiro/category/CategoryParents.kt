package neiro.category

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.backup.models.BackupCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import neiro.data.db.NeiroDb
import neiro.data.db.NeiroTables
import tachiyomi.domain.category.model.Category

/**
 * Categories nested under others, in [NeiroTables.CategoryParent]: one level, so a parent is never a child and a
 * category with children never gets a parent; no category is its own parent and the default category is neither. A
 * nesting goes when either category is deleted. Every change here also orders the categories so each child follows
 * its parent directly ([CategoryTree.arrange]), the order Mihon's lists show.
 */
@Inject
@SingleIn(AppScope::class)
class CategoryParents(private val db: NeiroDb) {

    /** Parent id by child id: now, then after each change, a category's deletion included. */
    fun observe(): Flow<Map<Long, Long>> = changes { get() }

    /** The user categories in their order, each with its parent ([rows]): now, then after each change of either. */
    fun observeRows(): Flow<List<NestRow>> = changes { rows() }

    private fun <T> changes(read: suspend () -> T): Flow<T> = callbackFlow {
        // A deleted category takes its rows through the table's triggers, inside Mihon's delete. Both listeners are in
        // place before the first read, so no write between them goes unseen
        val listener = db.onMihonChange("category", NeiroTables.CategoryParent.name) { trySend(Unit) }
        send(Unit)
        awaitClose { listener.close() }
    }
        .conflate()
        .map { read() }
        .distinctUntilChanged()
        .flowOn(Dispatchers.IO)

    /** The user categories in their order, each with its parent, read together. */
    suspend fun rows(): List<NestRow> = db.transaction { CategoryTree.arrange(order(), get()) }

    /**
     * Stores [rows], the user categories as a list with each child directly under its parent, in one transaction: the
     * nestings it changes, then the order (categories missing from [rows] go last). Returns false, changing nothing,
     * when a nesting breaks a rule or names a category that doesn't exist.
     */
    suspend fun store(rows: List<NestRow>): Boolean = try {
        db.transaction {
            val parents = get().toMutableMap()
            rows.filter { it.parent == null && it.id in parents }.forEach { row ->
                db.execute("DELETE FROM $TABLE WHERE category_id = ?", row.id)
                parents.remove(row.id)
            }
            rows.forEach { row ->
                val parent = row.parent ?: return@forEach
                if (parents[row.id] == parent) return@forEach
                if (!existing(row.id, parent) || !canNest(row.id, parent, parents)) throw Refused()
                insert(row.id, parent)
                parents[row.id] = parent
            }
            db.changed(NeiroTables.CategoryParent)
            arrangeOrder(rows.map { it.id })
        }
        true
    } catch (_: Refused) {
        false
    }

    /** Parent id by child id. */
    suspend fun get(): Map<Long, Long> =
        db.query("SELECT category_id, parent_id FROM $TABLE") { getLong(0)!! to getLong(1)!! }.toMap()

    /**
     * Nests [categoryId] under [parentId], replacing its parent if it had one. Returns false, changing nothing, when
     * either category doesn't exist or the nesting breaks a rule ([canNest]).
     */
    suspend fun setParent(categoryId: Long, parentId: Long): Boolean = db.transaction {
        val set = existing(categoryId, parentId) && canNest(categoryId, parentId, get())
        if (set) {
            insert(categoryId, parentId)
            db.changed(NeiroTables.CategoryParent)
            arrangeOrder()
        }
        set
    }

    /** Makes [categoryId] top-level again. */
    suspend fun clearParent(categoryId: Long) {
        db.transaction {
            if (db.execute("DELETE FROM $TABLE WHERE category_id = ?", categoryId) > 0) {
                db.changed(NeiroTables.CategoryParent)
                arrangeOrder()
            }
        }
    }

    /** Sets each backed-up category's [BackupCategory.neiroParent] from its [BackupCategory.id]. */
    suspend fun fillBackup(backups: List<BackupCategory>) {
        val parents = get()
        if (parents.isEmpty()) return
        val names = backups.associate { it.id to it.name }
        backups.forEach { backup -> backup.neiroParent = parents[backup.id]?.let(names::get) }
    }

    /**
     * Nests the restored categories as [backups] say, by name, after Mihon restored the categories. A category that
     * already has a parent keeps it, like Mihon keeps an existing category's settings; a nesting that breaks a rule
     * against the current ones is left out.
     */
    suspend fun restore(backups: List<BackupCategory>) {
        val nested = backups.filter { !it.neiroParent.isNullOrEmpty() }
        if (nested.isEmpty()) return
        db.transaction {
            // Mihon matches categories by name, the last in order on a duplicate (associateBy in MangaRestorer)
            val ids = db.query("SELECT id, name FROM category WHERE id > 0 ORDER BY `order`") {
                getString(1)!! to getLong(0)!!
            }.toMap()
            val parents = get().toMutableMap()
            nested.forEach { backup ->
                val child = ids[backup.name] ?: return@forEach
                val parent = ids[backup.neiroParent] ?: return@forEach
                if (child !in parents && canNest(child, parent, parents)) {
                    db.execute("INSERT INTO $TABLE(category_id, parent_id) VALUES (?, ?)", child, parent)
                    parents[child] = parent
                }
            }
            db.changed(NeiroTables.CategoryParent)
            arrangeOrder()
        }
    }

    private suspend fun insert(categoryId: Long, parentId: Long) {
        db.execute(
            "INSERT INTO $TABLE(category_id, parent_id) VALUES (?, ?) " +
                "ON CONFLICT(category_id) DO UPDATE SET parent_id = excluded.parent_id",
            categoryId,
            parentId,
        )
    }

    /** The user categories' ids in their order. */
    private suspend fun order(): List<Long> = db.query("SELECT id FROM category WHERE id > 0 ORDER BY `order`") {
        getLong(0)!!
    }

    /**
     * Orders the user categories as [wanted] (the current order when null; categories it lacks go last) with each
     * child moved directly under its parent. Runs inside the caller's transaction.
     */
    private suspend fun arrangeOrder(wanted: List<Long>? = null) {
        val current = order()
        val base = if (wanted == null) {
            current
        } else {
            val present = current.toSet()
            val listed = wanted.toSet()
            wanted.filter { it in present } + current.filterNot { it in listed }
        }
        val arranged = CategoryTree.arrange(base, get()).map { it.id }
        if (arranged == current) return
        // `order` is unique: out of the way first, as Mihon's updateAllOrders
        arranged.forEachIndexed { index, id ->
            db.execute("UPDATE category SET `order` = ? WHERE id = ?", -index - 2L, id)
        }
        arranged.forEachIndexed { index, id ->
            db.execute("UPDATE category SET `order` = ? WHERE id = ?", index.toLong(), id)
        }
        db.mihonChanged("category")
    }

    private class Refused : Exception()

    private suspend fun existing(vararg ids: Long): Boolean = ids.all { id ->
        db.queryOne("SELECT 1 FROM category WHERE id = ?", id) { } != null
    }

    companion object {
        private const val TABLE = "neiro_category_parent"

        /**
         * Whether [categoryId] may be nested under [parentId] given the nestings [parents] (parent id by child id): both
         * are user categories, different, [parentId] isn't a child and [categoryId] has no children. [categoryId]'s own
         * current parent doesn't count against it.
         */
        fun canNest(categoryId: Long, parentId: Long, parents: Map<Long, Long>): Boolean =
            categoryId > Category.UNCATEGORIZED_ID &&
                parentId > Category.UNCATEGORIZED_ID &&
                categoryId != parentId &&
                parentId !in parents &&
                parents.values.none { it == categoryId }

        /** The categories of [categories] that [categoryId] may be nested under, in their order. */
        fun parentChoices(categoryId: Long, categories: List<Category>, parents: Map<Long, Long>): List<Category> =
            categories.filter { canNest(categoryId, it.id, parents) }
    }
}
