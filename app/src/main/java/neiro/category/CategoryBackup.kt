package neiro.category

import dev.zacsweers.metro.Inject
import eu.kanade.tachiyomi.data.backup.models.BackupCategory
import neiro.library.ViewImages
import neiro.library.ViewLocks

/**
 * What Neiro keeps of a category in a backup: its parent ([CategoryParents]), its image ([ViewImages]) and its lock
 * ([ViewLocks]).
 */
@Inject
class CategoryBackup(
    private val parents: CategoryParents,
    private val images: ViewImages,
    private val locks: ViewLocks,
) {
    /** Sets Neiro's fields of each backed-up category. */
    suspend fun fill(backups: List<BackupCategory>) {
        parents.fillBackup(backups)
        images.fillBackup(backups)
        locks.fillBackup(backups)
    }

    /** Restores Neiro's fields, by category name, after Mihon restored the categories. */
    suspend fun restore(backups: List<BackupCategory>) {
        parents.restore(backups)
        images.restore(backups)
        locks.restore(backups)
    }
}
