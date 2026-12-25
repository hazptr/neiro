package neiro.setup

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.icerock.moko.resources.StringResource
import eu.kanade.presentation.more.settings.screen.SettingsTrackingScreen
import eu.kanade.presentation.more.settings.screen.openSettings
import eu.kanade.presentation.more.settings.widget.TextPreferenceWidget
import eu.kanade.tachiyomi.util.storage.getUriCompat
import eu.kanade.tachiyomi.util.system.toast
import mihon.core.metro.metroGraph
import mihon.core.navigation.LocalNavigator
import mihon.presentation.core.util.isTabletUi
import neiro.browse.AddStoreDialog
import neiro.browse.MigrateSourcesRoute
import neiro.downloads.DownloadLocation
import neiro.look.appLook
import neiro.look.lookColors
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.TextButton
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import java.io.File
import kotlin.math.roundToInt

/** What there is to do now, the most pressing first. */
@Composable
internal fun currentNeeds(): List<Need> {
    val context = LocalContext.current
    val needs = remember { context.metroGraph<SetupGraph>().needs }
    return needs.current.collectAsStateWithLifecycle().value
}

/** What settles a [need] in one tap, and the dialogs it opens. */
@Composable
private fun settling(need: Need?): () -> Unit {
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    val isTabletUi = isTabletUi()
    val graph = remember { context.metroGraph<SetupGraph>() }
    val pick = rememberRestorePicker()
    var addStore by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf<FileProblem?>(null) }

    if (addStore) AddStoreDialog(onDismissRequest = { addStore = false })
    details?.let {
        FileProblemDialog(it) {
            details = null
            graph.restore.problemSeen()
        }
    }
    return {
        when (need) {
            null -> Unit
            is Need.Restoring -> graph.restore.cancel()
            Need.Stopped -> if (!graph.restore.again()) pick()
            is Need.BadFile -> details = need.problem
            is Need.Getting -> graph.missingSources.cancel()
            Need.Unreachable -> graph.missingSources.missing.value?.let(graph.missingSources::get)
            is Need.NotAllowed -> graph.missingSources.get(need.sources)
            is Need.Missing -> graph.missingSources.get(need.sources)
            is Need.NotDownloaded -> graph.missingSources.get(need.sources)
            is Need.NoStore -> addStore = true
            is Need.Elsewhere -> {
                graph.needs.elsewhereSeen(need.sources)
                navigator.push(MigrateSourcesRoute)
            }
            is Need.NotRestored -> {
                openLog(context, graph.restore.log.get())
                graph.restore.failed.set(0)
            }
            Need.NoFolder -> DownloadLocation.choose(graph.restore.startFolder())
            is Need.LoggedOut -> navigator.openSettings(SettingsTrackingScreen, isTabletUi)
        }
    }
}

/** A row of More, which says what there is to do of what it is [about]. */
@Composable
fun NeedRow(title: String, icon: ImageVector, onPreferenceClick: () -> Unit, about: (Need) -> Boolean) {
    val need = currentNeeds().find { !it.isNow && about(it) }
    val settle = settling(need)
    TextPreferenceWidget(
        title = title,
        subtitle = need?.let { needText(it) },
        icon = icon,
        widget = need?.let {
            { TextButton(onClick = settle) { Text(stringResource(it.action)) } }
        },
        onPreferenceClick = onPreferenceClick,
    )
}

/** Settles a [need] in one tap: what it is, and what that does. */
@Composable
internal fun NeedLine(need: Need, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.fillMaxWidth().clickable(role = Role.Button, onClick = settling(need)),
        contentAlignment = Alignment.BottomStart,
    ) {
        Row(
            modifier = Modifier.heightIn(min = 48.dp).padding(horizontal = appLook.margin),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = needText(need),
                modifier = Modifier.weight(1f),
                color = lookColors.ink,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(need.action),
                color = lookColors.accent,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
        need.share?.let { appLook.progress(it, Modifier.fillMaxWidth().padding(horizontal = appLook.margin)) }
    }
}

/** The [problem]'s reason in full. */
@Composable
internal fun FileProblemDialog(problem: FileProblem, onDismissRequest: () -> Unit) = AlertDialog(
    onDismissRequest = onDismissRequest,
    title = { Text(stringResource(problem.kind.title)) },
    text = problem.reason.takeIf { it.isNotEmpty() }?.let { { Text(it) } },
    confirmButton = { TextButton(onClick = onDismissRequest) { Text(stringResource(MR.strings.action_ok)) } },
)

@Composable
internal fun needText(need: Need): String = when (need) {
    is Need.Restoring -> stringResource(MR.strings.neiro_restore_running, (need.share * 100).roundToInt())
    Need.Stopped -> stringResource(MR.strings.neiro_restore_stopped)
    is Need.BadFile -> stringResource(need.problem.kind.title)
    is Need.Getting -> stringResource(MR.strings.neiro_sources_getting, need.done, need.total)
    Need.Unreachable -> stringResource(MR.strings.neiro_sources_unreachable)
    is Need.NotAllowed -> stringResource(MR.strings.neiro_sources_not_allowed)
    is Need.Missing -> missing(need.sources)
    is Need.NoStore -> missing(need.sources)
    is Need.NotDownloaded -> stringResource(MR.strings.neiro_sources_not_downloaded, need.sources.size)
    is Need.Elsewhere -> stringResource(MR.strings.neiro_sources_elsewhere, need.sources.size)
    is Need.NotRestored -> stringResource(MR.strings.neiro_restore_failed, need.count)
    Need.NoFolder -> stringResource(MR.strings.no_location_set)
    is Need.LoggedOut ->
        pluralStringResource(MR.plurals.neiro_setup_logged_out, need.trackers, need.trackers)
}

@Composable
private fun missing(sources: List<Long>): String =
    pluralStringResource(MR.plurals.neiro_sources_missing, sources.size, sources.size)

private val Need.action: StringResource
    get() = when (this) {
        is Need.Restoring, is Need.Getting -> MR.strings.action_cancel
        Need.Stopped -> MR.strings.action_restore
        is Need.BadFile -> MR.strings.neiro_browse_details
        Need.Unreachable, is Need.NotAllowed, is Need.NotDownloaded -> MR.strings.action_retry
        is Need.Missing -> MR.strings.neiro_sources_get
        is Need.NoStore -> MR.strings.neiro_browse_add_store
        is Need.Elsewhere, is Need.NotRestored -> MR.strings.neiro_setup_show
        Need.NoFolder -> MR.strings.neiro_setup_choose
        is Need.LoggedOut -> MR.strings.login
    }

private val Need.share: Float?
    get() = when (this) {
        is Need.Restoring -> share
        is Need.Getting -> done / total.coerceAtLeast(1).toFloat()
        else -> null
    }

private fun openLog(context: Context, path: String) {
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(File(path).getUriCompat(context), "text/plain")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        context.toast(MR.strings.no_app_found)
    }
}

/** What there is to do of [kind], in a list. */
internal fun LazyListScope.needLines(kind: (Need) -> Boolean) {
    item(key = "needs", contentType = "needs") {
        Column { currentNeeds().filter(kind).forEach { NeedLine(it) } }
    }
}
