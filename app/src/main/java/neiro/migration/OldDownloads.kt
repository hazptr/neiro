package neiro.migration

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.source.service.SourcePreferences
import mihon.core.metro.metroGraph
import mihon.domain.migration.models.MigrationFlag
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.getAndSet
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.LabeledCheckbox
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.collectAsState
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

/** What a migration does with the old entry's downloads. */
enum class OldDownloadsAction { KEEP, DELETE, MOVE_TO_LOCAL }

/**
 * Delete is Mihon's own [MigrationFlag.REMOVE_DOWNLOAD]; Move to Local source is a separate preference that only
 * counts while that flag is off, so Mihon's flags keep their meaning.
 */
@Inject
@SingleIn(AppScope::class)
class OldDownloadsPreferences(preferenceStore: PreferenceStore) {

    val moveToLocal = preferenceStore.getBoolean("pref_neiro_migration_downloads_to_local", false)

    /** Migrate moves the old entry's downloads onto the new entry's matching chapters. */
    val moveToTarget = preferenceStore.getBoolean("pref_neiro_migration_downloads_to_target", true)

    /** Copy copies them there; the old entry keeps its own. */
    val copyToTarget = preferenceStore.getBoolean("pref_neiro_migration_downloads_copy_to_target", false)

    /** Where a bulk run's "Allow any group" starts. */
    val anyGroup = preferenceStore.getBoolean("pref_neiro_migration_downloads_any_group", false)

    fun action(flags: Set<MigrationFlag>): OldDownloadsAction =
        oldDownloadsAction(MigrationFlag.REMOVE_DOWNLOAD in flags, moveToLocal.get())
}

internal fun oldDownloadsAction(removeDownloads: Boolean, moveToLocal: Boolean): OldDownloadsAction = when {
    removeDownloads -> OldDownloadsAction.DELETE
    moveToLocal -> OldDownloadsAction.MOVE_TO_LOCAL
    else -> OldDownloadsAction.KEEP
}

private val options = listOf(
    OldDownloadsAction.KEEP to MR.strings.neiro_migration_old_downloads_keep,
    OldDownloadsAction.DELETE to MR.strings.neiro_migration_old_downloads_delete,
    OldDownloadsAction.MOVE_TO_LOCAL to MR.strings.neiro_migration_old_downloads_local,
)

@Composable
private fun rememberOldDownloadsPreferences(): OldDownloadsPreferences = remember {
    Injekt.get<Application>().metroGraph<NeiroMigrationGraph>().oldDownloadsPreferences
}

/**
 * The migrate dialog's row for [MigrationFlag.REMOVE_DOWNLOAD]: Keep, Delete or Move to Local source.
 * [removeDownloads] is the dialog's own selection of the flag; [toggleRemoveDownloads] flips it.
 */
@Composable
fun OldDownloadsDialogRow(removeDownloads: Boolean, toggleRemoveDownloads: () -> Unit) {
    val preferences = rememberOldDownloadsPreferences()
    val moveToLocal by preferences.moveToLocal.collectAsState()
    val selected = oldDownloadsAction(removeDownloads, moveToLocal)
    ToTargetChoices(preferences, showAnyGroup = false)
    OldDownloadsChoice(
        selected = selected,
        onSelect = { action ->
            preferences.moveToLocal.set(action == OldDownloadsAction.MOVE_TO_LOCAL)
            if ((action == OldDownloadsAction.DELETE) != removeDownloads) toggleRemoveDownloads()
        },
        modifier = Modifier.padding(vertical = 8.dp),
    )
}

/** The bulk migration sheet's row, in place of its delete-downloads switch. */
@Composable
fun OldDownloadsSheetItem(sourcePreferences: SourcePreferences) {
    val preferences = rememberOldDownloadsPreferences()
    val flags by sourcePreferences.migrationFlags.collectAsState()
    val moveToLocal by preferences.moveToLocal.collectAsState()
    val selected = oldDownloadsAction(MigrationFlag.REMOVE_DOWNLOAD in flags, moveToLocal)
    ToTargetChoices(preferences, showAnyGroup = true, modifier = Modifier.padding(horizontal = 16.dp))
    OldDownloadsChoice(
        selected = selected,
        onSelect = { action ->
            preferences.moveToLocal.set(action == OldDownloadsAction.MOVE_TO_LOCAL)
            sourcePreferences.migrationFlags.getAndSet {
                if (action == OldDownloadsAction.DELETE) {
                    it + MigrationFlag.REMOVE_DOWNLOAD
                } else {
                    it - MigrationFlag.REMOVE_DOWNLOAD
                }
            }
        },
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

/** Move (Migrate) and copy (Copy) onto the new entry's chapters; [showAnyGroup] adds a bulk run's group switch. */
@Composable
private fun ToTargetChoices(
    preferences: OldDownloadsPreferences,
    showAnyGroup: Boolean,
    modifier: Modifier = Modifier,
) {
    val moveToTarget by preferences.moveToTarget.collectAsState()
    val copyToTarget by preferences.copyToTarget.collectAsState()
    val anyGroup by preferences.anyGroup.collectAsState()
    Column(modifier = modifier) {
        LabeledCheckbox(
            label = stringResource(MR.strings.neiro_migration_move_downloads),
            checked = moveToTarget,
            onCheckedChange = { preferences.moveToTarget.set(it) },
        )
        LabeledCheckbox(
            label = stringResource(MR.strings.neiro_migration_copy_downloads),
            checked = copyToTarget,
            onCheckedChange = { preferences.copyToTarget.set(it) },
        )
        if (showAnyGroup) {
            LabeledCheckbox(
                label = stringResource(MR.strings.neiro_migration_downloads_any_group),
                checked = anyGroup,
                enabled = moveToTarget || copyToTarget,
                onCheckedChange = { preferences.anyGroup.set(it) },
            )
        }
    }
}

@Composable
private fun OldDownloadsChoice(
    selected: OldDownloadsAction,
    onSelect: (OldDownloadsAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Text(
            text = stringResource(MR.strings.neiro_migration_old_downloads),
            style = MaterialTheme.typography.bodyLarge,
        )
        SingleChoiceSegmentedButtonRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
        ) {
            options.forEachIndexed { index, (action, label) ->
                SegmentedButton(
                    selected = action == selected,
                    onClick = { onSelect(action) },
                    shape = SegmentedButtonDefaults.itemShape(index, options.size),
                ) {
                    Text(stringResource(label), maxLines = 1)
                }
            }
        }
        if (selected == OldDownloadsAction.MOVE_TO_LOCAL) {
            Text(
                text = stringResource(MR.strings.neiro_migration_old_downloads_local_summary),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}
