package neiro.updates

import android.app.Application
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.zacsweers.metrox.viewmodel.metroViewModel
import eu.kanade.presentation.util.relativeTimeSpanString
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.ui.updates.UpdatesViewModel
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import mihon.app.di.appGraph
import mihon.core.navigation.LocalNavigator
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.KeyboardArrowRight
import mihon.icons.materialsymbols.rounded.Close
import mihon.icons.materialsymbols.rounded.Refresh
import neiro.home.onHome
import neiro.library.HiddenSeries
import neiro.look.dotted
import neiro.look.lookCard
import neiro.look.lookMargin
import neiro.look.lookProgress
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.time.Duration.Companion.seconds

/** What the updates screens show, read again after each change; null until first read. */
internal data class UpdatesState(
    /** The library series whose latest update failed or skipped them. */
    val problems: List<SeriesResult>,
    val runs: List<RunSummary>,
    /** The problems' sources, by id. */
    val sources: Map<Long, Source>,
) {
    /** The latest update, while it has series left to check. */
    val stopped: RunSummary? get() = runs.firstOrNull()?.takeIf { it.unfinished }

    val failed: Int get() = problems.count { it.status == SeriesStatus.Failed }
}

/** Reads them as long as it [isFollowing], and has the last ones from then on. */
@Composable
internal fun rememberUpdates(isFollowing: Boolean = true): State<UpdatesState?> = produceState(null, isFollowing) {
    if (!isFollowing) return@produceState
    val store = updatesGraph().updateStore
    HiddenSeries.hidden
        .flatMapLatest { hidden ->
            store.observe(library = true) {
                val problems = store.problems().filterNot { it.mangaId in hidden }
                UpdatesState(problems, store.runs(hidden), sources(problems))
            }
        }
        .collect { value = it }
}

/** The sources of [results], by id. */
internal suspend fun sources(results: List<SeriesResult>): Map<Long, Source> {
    val manager = Injekt.get<Application>().appGraph.sourceManager
    return results.mapTo(HashSet()) { it.sourceId }.associateWith { manager.getOrStub(it) }
}

/** A source's name with its language, or as much of it as is known of one that isn't installed. */
internal fun sourceLabel(source: Source?, id: Long): String {
    val label = source?.toString()?.takeIf { it != id.toString() }
    return label ?: source?.name?.takeIf { it.isNotBlank() } ?: id.toString()
}

/** The update running now, without the names of the series locked views hide; null while none runs. */
@Composable
internal fun rememberRunning(): State<RunningUpdate?> {
    val flow = remember {
        combine(updatesGraph().updateRuns.running, HiddenSeries.hidden) { running, hidden ->
            running?.copy(current = running.current.filterNot { it.first in hidden })
        }
    }
    return flow.collectAsState(initial = null)
}

/**
 * The Updates tab's first line: the update running now, the one that stopped, or when the last one was with its
 * failures. Opens the updates screen. [lastUpdated]: Mihon's time, for before the first recorded update.
 */
@Composable
fun UpdatesHeader(lastUpdated: Long, modifier: Modifier = Modifier) {
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val running by rememberRunning()
    // A running update writes them all the time, and the line says nothing of them
    val updates by rememberUpdates(isFollowing = running == null)
    val open = { navigator.push(LibraryUpdatesRoute) }
    val now = running
    val stopped = updates?.stopped
    if (now != null || stopped != null) {
        UpdateCard(now, stopped, modifier.padding(horizontal = lookMargin(16.dp), vertical = 8.dp), onClick = open)
        return
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = open)
            .heightIn(min = 48.dp)
            .padding(horizontal = lookMargin(16.dp)),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(
                MR.strings.updates_last_update_info,
                relativeTimeSpanString(updates?.runs?.firstOrNull()?.startedAt ?: lastUpdated),
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        val failed = updates?.failed ?: 0
        if (failed > 0) {
            Text(
                text = stringResource(MR.strings.neiro_updates_failed_count, failed),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.error,
            )
        }
        // Home has no bar for it
        if (onHome()) {
            val viewModel = metroViewModel<UpdatesViewModel>()
            IconButton(onClick = { scope.launch { val _ = viewModel.updateLibrary() } }) {
                Icon(MaterialSymbols.Rounded.Refresh, stringResource(MR.strings.action_update_library))
            }
        } else {
            Icon(
                MaterialSymbols.AutoMirroredRounded.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/** The [running] update with its progress and Cancel, or else the [stopped] one with Continue. */
@Composable
internal fun UpdateCard(
    running: RunningUpdate?,
    stopped: RunSummary?,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val runs = remember { updatesGraph().updateRuns }
    val content: @Composable ColumnScope.() -> Unit = {
        if (running != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(MR.strings.neiro_updates_running),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = listOfNotNull(
                            stringResource(MR.strings.neiro_updates_progress, running.done, running.total),
                            running.failed.takeIf { it > 0 }
                                ?.let { stringResource(MR.strings.neiro_updates_failed_count, it) },
                        ).dotted(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { scope.launch { runs.cancel() } }) {
                    Icon(MaterialSymbols.Rounded.Close, stringResource(MR.strings.action_cancel))
                }
            }
            val progress by animateFloatAsState(
                if (running.total > 0) running.done.toFloat() / running.total else 0f,
                label = "update",
            )
            val bar = Modifier.fillMaxWidth().padding(end = 12.dp, top = 4.dp, bottom = 4.dp)
            if (!lookProgress({ progress }, bar)) {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = bar,
                    trackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
                    drawStopIndicator = {},
                )
            }
            // One line, even with nothing to name, so the card keeps its height through the update
            Text(
                text = running.current.joinToString { it.second },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(end = 12.dp),
            )
            if (running.large) {
                Text(
                    text = stringResource(MR.strings.neiro_updates_large),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(end = 12.dp, top = 4.dp),
                )
            }
        } else if (stopped != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(runStateText(stopped).orEmpty(), style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = listOfNotNull(
                            relativeTimeSpanString(stopped.startedAt),
                            UpdateSchedule.stopLabel(stopped.reason)?.let { stringResource(it) },
                        ).dotted(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                var starting by remember { mutableStateOf(false) }
                TextButton(
                    enabled = !starting,
                    onClick = {
                        starting = true
                        scope.launch {
                            if (runs.resume(stopped)) {
                                withTimeoutOrNull(5.seconds) { runs.running.first { it != null } }
                            } else {
                                context.toast(MR.strings.update_already_running)
                            }
                            starting = false
                        }
                    },
                ) {
                    Text(stringResource(MR.strings.neiro_updates_continue))
                }
            }
        }
    }
    val click = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
    if (lookCard(modifier.fillMaxWidth().then(click).animateContentSize(), content)) return
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = click
                .animateContentSize()
                .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            content = content,
        )
    }
}

/** How far an update got that is stopped or [live], running now; null for one that checked everything. */
@Composable
internal fun runStateText(run: RunSummary, live: Boolean = false): String? = when {
    live -> stringResource(MR.strings.neiro_updates_progress, run.checked, run.total)
    !run.unfinished -> null
    run.state == RunState.Paused -> stringResource(MR.strings.neiro_updates_paused, run.checked, run.total)
    else -> stringResource(MR.strings.neiro_updates_stopped, run.checked, run.total)
}
