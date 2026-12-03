package neiro.migration

import android.net.Uri
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import mihon.core.metro.AppCoroutineScope
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore

/**
 * A downloaded chapter that wasn't moved to Local source because the Local folder already has a file of that name.
 * The download stays with the old entry until the user picks a side.
 */
data class DownloadConflict(
    val oldMangaId: Long,
    val oldSourceId: Long,
    val oldTitle: String,
    val localDir: String,
    val fileName: String,
) {
    // Each part URL-encoded, so the separator never appears inside one and the stored text stays plain
    internal fun encode() = listOf(oldMangaId.toString(), oldSourceId.toString(), oldTitle, localDir, fileName)
        .joinToString(SEPARATOR) { Uri.encode(it) }

    internal companion object {
        private const val SEPARATOR = "|"

        fun decode(value: String): DownloadConflict? {
            val parts = value.split(SEPARATOR).map { Uri.decode(it) }
            if (parts.size != 5) return null
            return DownloadConflict(
                oldMangaId = parts[0].toLongOrNull() ?: return null,
                oldSourceId = parts[1].toLongOrNull() ?: return null,
                oldTitle = parts[2],
                localDir = parts[3],
                fileName = parts[4],
            )
        }
    }
}

enum class ConflictChoice { KEEP_LOCAL, KEEP_NEW, KEEP_BOTH }

/** The unresolved conflicts. Kept as app state, not backed up: they name database ids and files on this device. */
@Inject
@SingleIn(AppScope::class)
class DownloadConflictStore(
    preferenceStore: PreferenceStore,
    @AppCoroutineScope scope: CoroutineScope,
) {
    private val stored = preferenceStore.getStringSet(Preference.appStateKey("neiro_migration_download_conflicts"))

    val conflicts: StateFlow<List<DownloadConflict>> = stored.changes()
        .map { set -> set.mapNotNull(DownloadConflict::decode).sortedWith(order) }
        .stateIn(scope, SharingStarted.Eagerly, stored.get().mapNotNull(DownloadConflict::decode).sortedWith(order))

    private val _announce = MutableStateFlow(false)

    /** Set when a migration added conflicts, until the conflict screen has been shown for them. */
    val announce: StateFlow<Boolean> = _announce.asStateFlow()

    fun add(conflicts: List<DownloadConflict>) {
        if (conflicts.isEmpty()) return
        synchronized(this) { stored.set(stored.get() + conflicts.map { it.encode() }) }
        _announce.value = true
    }

    /** Read from the stored set itself, which a remove updates at once. */
    fun isPending(conflict: DownloadConflict): Boolean = conflict.encode() in stored.get()

    fun remove(conflict: DownloadConflict) {
        synchronized(this) { stored.set(stored.get() - conflict.encode()) }
    }

    fun announced() {
        _announce.value = false
    }

    private companion object {
        val order = compareBy<DownloadConflict>({ it.localDir.lowercase() }, { it.fileName.lowercase() })
    }
}

@ContributesTo(AppScope::class)
interface NeiroMigrationGraph {
    val oldDownloadsPreferences: OldDownloadsPreferences
    val downloadConflictStore: DownloadConflictStore
    val moveDownloadsToLocal: MoveDownloadsToLocal
    val downloadReviewRequests: DownloadReviewRequests
    val downloadFiles: DownloadFiles
}
