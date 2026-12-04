package neiro.migration

import android.app.Application
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.download.DownloadManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import mihon.core.metro.metroGraph
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Check
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.getEnum
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.manga.model.Manga
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.padding
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

@Inject
@SingleIn(AppScope::class)
class MigrateDownloadsPreferences(preferenceStore: PreferenceStore) {

    /**
     * The migration takes the old entry's downloads along: Migrate moves them, Copy copies them. Off: they stay with
     * the old entry.
     */
    val downloads = preferenceStore.getBoolean("pref_neiro_migration_downloads", true)

    /** The not-moved choice a review starts from: the last one made. */
    val notMoved = preferenceStore.getEnum("pref_neiro_migration_not_moved", NotMovedAction.KEEP)
}

@ContributesTo(AppScope::class)
interface NeiroMigrationGraph {
    val migrateDownloadsPreferences: MigrateDownloadsPreferences
    val downloadReviewRequests: DownloadReviewRequests
    val downloadFiles: DownloadFiles
    val downloadManager: DownloadManager
    val getChaptersByMangaId: GetChaptersByMangaId
}

internal fun migrationGraph() = Injekt.get<Application>().metroGraph<NeiroMigrationGraph>()

/**
 * The migrate dialog's Downloads checkbox, in place of Mihon's delete-downloads one, with the count of [current]'s
 * downloaded chapters (what the review lists; files no chapter names aren't counted).
 */
@Composable
fun DownloadsDialogRow(current: Manga) {
    val graph = remember { migrationGraph() }
    val selected by graph.migrateDownloadsPreferences.downloads.collectAsState()
    val count by produceState<Int?>(null, current.id) {
        value = withContext(Dispatchers.IO) {
            graph.downloadManager.getDownloadedChapterIds(graph.getChaptersByMangaId.await(current.id), current).size
        }
    }
    Row(
        modifier = Modifier
            .clip(MaterialTheme.shapes.small)
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Checkbox) { graph.migrateDownloadsPreferences.downloads.set(!selected) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        Checkbox(checked = selected, onCheckedChange = null)
        Text(text = stringResource(MR.strings.neiro_migration_downloads), modifier = Modifier.weight(1f))
        count?.let {
            Text(
                text = it.toString(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** The bulk migration sheet's Downloads chip, among Mihon's data chips. */
@Composable
fun DownloadsSheetItem() {
    val preferences = remember { migrationGraph().migrateDownloadsPreferences }
    val selected by preferences.downloads.collectAsState()
    FilterChip(
        selected = selected,
        onClick = { preferences.downloads.set(!selected) },
        label = { Text(stringResource(MR.strings.neiro_migration_downloads)) },
        leadingIcon = {
            if (selected) Icon(imageVector = MaterialSymbols.Rounded.Check, contentDescription = null)
        },
    )
}
