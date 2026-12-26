package neiro.updates

import android.content.Context
import android.content.Intent
import android.text.format.DateFormat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import dev.icerock.moko.resources.StringResource
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.AppBarActions
import eu.kanade.presentation.components.relativeDateText
import eu.kanade.presentation.util.relativeTimeSpanString
import eu.kanade.presentation.util.toDurationString
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.util.system.cancelNotification
import eu.kanade.tachiyomi.util.system.copyToClipboard
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import mihon.app.di.appGraph
import mihon.core.navigation.LocalNavigator
import mihon.core.navigation.MangaRoute
import mihon.core.navigation.MigrationConfigRoute
import mihon.core.navigation.WebViewRoute
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.ContentCopy
import mihon.icons.materialsymbols.rounded.Schedule
import mihon.icons.materialsymbols.rounded.Share
import neiro.library.HiddenSeries
import neiro.look.lookMargin
import neiro.updates.UpdateLists.failures
import neiro.updates.UpdateLists.skips
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.LoadingScreen
import java.util.Date
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/** The library update running or stopped, the next one, and the series the latest updates failed or skipped. */
@Serializable
data object LibraryUpdatesRoute : NavKey

/** The last library updates. */
@Serializable
data object UpdateHistoryRoute : NavKey

/** What the update [run] did with each series. */
@Serializable
data class UpdateRunRoute(val run: Long) : NavKey

@Composable
fun LibraryUpdatesScreen() {
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val runs = remember { updatesGraph().updateRuns }
    val updates by rememberUpdates()
    val running by rememberRunning()
    // The rest of the screen doesn't follow its progress
    val busy by remember { derivedStateOf { running != null } }
    val next by remember { updatesGraph().updateSchedule.next }.collectAsState(initial = null)
    val groups = rememberSaveable(saver = Groups.Saver) { Groups() }
    val problems = updates?.problems.orEmpty()
    val failed = remember(problems) { UpdateModel.failures(problems) }
    val skipped = remember(problems) { UpdateModel.skips(problems) }
    val shareable = remember(problems) {
        HiddenSeries.notifiable(problems) { it.mangaId }.any { it.status == SeriesStatus.Failed }
    }
    val failing = remember(problems) { UpdateModel.keepFailing(problems) }
    // Its count and errors are here now
    LaunchedEffect(Unit) { context.cancelNotification(Notifications.ID_LIBRARY_ERROR) }
    val actions = ResultActions(
        open = { navigator.push(MangaRoute(it.mangaId)) },
        retry = { series ->
            scope.launch {
                if (!runs.retry(series.map { it.mangaId })) {
                    snackbar.showSnackbar(context.stringResource(MR.strings.update_already_running))
                }
            }
        },
        webView = { source ->
            navigator.push(WebViewRoute(url = source.baseUrl, initialTitle = source.name, sourceId = source.id))
        },
        busy = busy,
    )

    Scaffold(
        topBar = { scrollBehavior ->
            AppBar(
                title = stringResource(MR.strings.neiro_updates_title),
                navigateUp = navigator::pop,
                actions = {
                    AppBarActions(
                        buildList {
                            add(
                                AppBar.Action(
                                    title = stringResource(MR.strings.neiro_updates_history),
                                    icon = MaterialSymbols.Rounded.Schedule,
                                    onClick = { navigator.push(UpdateHistoryRoute) },
                                ),
                            )
                            if (shareable) {
                                add(
                                    AppBar.OverflowAction(
                                        title = stringResource(MR.strings.neiro_updates_share),
                                        icon = MaterialSymbols.Rounded.Share,
                                        onClick = {
                                            shareReport(context, report(context, problems, updates?.sources.orEmpty()))
                                        },
                                    ),
                                )
                                add(
                                    AppBar.OverflowAction(
                                        title = stringResource(MR.strings.neiro_updates_copy),
                                        icon = MaterialSymbols.Rounded.ContentCopy,
                                        onClick = {
                                            context.copyToClipboard(
                                                context.stringResource(MR.strings.neiro_updates_title),
                                                report(context, problems, updates?.sources.orEmpty()),
                                            )
                                        },
                                    ),
                                )
                            }
                        }.toImmutableList(),
                    )
                },
                scrollBehavior = scrollBehavior,
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val state = updates
        if (state == null) {
            LoadingScreen(Modifier.padding(padding))
            return@Scaffold
        }
        LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = padding) {
            item(key = "status") {
                if (running != null || state.stopped != null) {
                    UpdateCard(
                        running,
                        state.stopped,
                        Modifier.padding(horizontal = lookMargin(16.dp), vertical = 8.dp),
                    )
                } else {
                    val last = state.runs.firstOrNull()?.startedAt
                        ?: remember { context.appGraph.libraryPreferences.lastUpdatedTimestamp.get() }
                    StatusLine(stringResource(MR.strings.updates_last_update_info, relativeTimeSpanString(last)))
                }
            }
            next?.takeIf { it != NextUpdate.Running }?.let { item(key = "next") { StatusLine(nextUpdateText(it)) } }
            if (failing.isNotEmpty()) {
                item(key = "keep-failing") {
                    KeepFailing(failing.size) { navigator.push(MigrationConfigRoute(failing.map { it.mangaId })) }
                }
            }
            if (failed.isNotEmpty()) {
                item(key = "failed") {
                    val all = failed.flatMap { it.series }
                    SectionHeader(stringResource(MR.strings.neiro_updates_failed), all.size) {
                        RetryAll(MR.strings.neiro_updates_retry_all, all, actions)
                    }
                }
                failures(failed, state.sources, groups, actions)
            }
            if (skipped.isNotEmpty()) {
                item(key = "skipped") {
                    SectionHeader(stringResource(MR.strings.neiro_updates_skipped), skipped.sumOf { it.series.size })
                }
                skips(skipped, groups, actions)
            }
            if (failed.isEmpty() && skipped.isEmpty()) empty(MR.strings.neiro_updates_no_failures)
        }
    }
}

private fun LazyListScope.empty(text: StringResource) = item(key = "empty") {
    StatusLine(stringResource(text))
}

@Composable
private fun StatusLine(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = lookMargin(16.dp), vertical = 4.dp),
    )
}

@Composable
private fun KeepFailing(count: Int, onMigrate: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(start = lookMargin(16.dp), end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = pluralStringResource(MR.plurals.neiro_updates_keep_failing, count, count),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onMigrate) { Text(stringResource(MR.strings.neiro_updates_migrate_failing)) }
    }
}

/** The failures as text, without the series of locked views, unlocked or not: it leaves the app. */
private fun report(context: Context, problems: List<SeriesResult>, sources: Map<Long, Source>): String =
    UpdateModel.report(
        failures = UpdateModel.failures(HiddenSeries.notifiable(problems) { it.mangaId }),
        sourceName = { sourceLabel(sources[it], it) },
        noError = context.stringResource(MR.strings.unknown_error),
    )

private fun shareReport(context: Context, report: String) {
    val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, report)
    try {
        context.startActivity(Intent.createChooser(intent, null))
    } catch (e: RuntimeException) {
        // A report too long for an intent
        context.toast(e.message)
    }
}

@Composable
fun UpdateHistoryScreen() {
    val navigator = LocalNavigator.current
    val updates by rememberUpdates()
    val next by remember { updatesGraph().updateSchedule.next }.collectAsState(initial = null)
    val live = liveRun()
    Scaffold(
        topBar = { scrollBehavior ->
            AppBar(
                title = stringResource(MR.strings.neiro_updates_history),
                subtitle = next?.let { nextUpdateText(it) },
                navigateUp = navigator::pop,
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        val runs = updates?.runs
        if (runs == null) {
            LoadingScreen(Modifier.padding(padding))
            return@Scaffold
        }
        LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = padding) {
            if (runs.isEmpty()) empty(MR.strings.neiro_updates_history_empty)
            items(runs, key = { it.id }) { run ->
                ListItem(
                    supportingContent = { Text(runCounts(run, run.id == live)) },
                    overlineContent = { Text(causeText(run.cause)) },
                    modifier = Modifier.clickable { navigator.push(UpdateRunRoute(run.id)) },
                ) { Text(runTime(run)) }
            }
        }
    }
}

/** The id of the update running now; null while none runs. */
@Composable
private fun liveRun(): Long? {
    val running by rememberRunning()
    val live by remember { derivedStateOf { running?.run } }
    return live
}

@Composable
private fun causeText(cause: RunCause): String = stringResource(
    when (cause) {
        RunCause.Automatic -> MR.strings.neiro_updates_cause_auto
        RunCause.Category -> MR.strings.neiro_updates_cause_category
        RunCause.Manual, RunCause.Retry -> MR.strings.neiro_updates_cause_manual
    },
)

/** When an update started and how long it ran. */
@Composable
private fun runTime(run: RunSummary): String {
    val context = LocalContext.current
    val started = Instant.fromEpochMilliseconds(run.startedAt)
    val time = DateFormat.getTimeFormat(context).format(Date(run.startedAt))
    val duration = run.activeMillis.takeIf { it >= 1000 }?.milliseconds?.toDurationString(context, fallback = "")
    return listOfNotNull("${relativeDateText(started)}, $time", duration?.takeIf { it.isNotEmpty() })
        .joinToString(" · ")
}

@Composable
private fun runCounts(run: RunSummary, live: Boolean): String = listOfNotNull(
    runStateText(run, live) ?: stringResource(MR.strings.neiro_updates_checked, run.checked),
    UpdateSchedule.stopLabel(run.reason)?.takeIf { run.unfinished && !live }?.let { stringResource(it) },
    run.newChapters.takeIf { it > 0 }?.let { stringResource(MR.strings.neiro_updates_new_count, it) },
    run.failed.takeIf { it > 0 }?.let { stringResource(MR.strings.neiro_updates_failed_count, it) },
    run.skipped.takeIf { it > 0 }?.let { stringResource(MR.strings.neiro_updates_skipped_count, it) },
).joinToString(" · ")

@Composable
fun UpdateRunScreen(route: UpdateRunRoute) {
    val navigator = LocalNavigator.current
    val updates by rememberUpdates()
    var sources by remember { mutableStateOf(emptyMap<Long, Source>()) }
    val results by produceState<List<SeriesResult>?>(null, route.run) {
        val store = updatesGraph().updateStore
        combine(store.observe(library = true) { store.results(route.run) }, HiddenSeries.hidden) { list, hidden ->
            list.filterNot { it.mangaId in hidden }
        }.collect {
            sources = sources(it)
            value = it
        }
    }
    val groups = rememberSaveable(saver = Groups.Saver) { Groups() }
    val actions = ResultActions(open = { navigator.push(MangaRoute(it.mangaId)) })
    val run = updates?.runs?.firstOrNull { it.id == route.run }
    val live = liveRun()
    Scaffold(
        topBar = { scrollBehavior ->
            AppBar(
                title = run?.let { runTime(it) } ?: stringResource(MR.strings.neiro_updates_title),
                subtitle = run?.let { runCounts(it, it.id == live) },
                navigateUp = navigator::pop,
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        val list = results
        if (list == null) {
            LoadingScreen(Modifier.padding(padding))
            return@Scaffold
        }
        val new = remember(list) { list.filter { it.newChapters > 0 } }
        val failed = remember(list) { UpdateModel.failures(list) }
        val skipped = remember(list) { UpdateModel.skips(list) }
        val pending = remember(list) { list.filter { it.status == SeriesStatus.Pending } }
        LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = padding) {
            if (new.isNotEmpty()) {
                item(key = "new") { SectionHeader(stringResource(MR.strings.neiro_updates_new), new.size) }
                items(new, key = { "new-${it.mangaId}" }) { series ->
                    SeriesRow(
                        series,
                        stringResource(MR.strings.neiro_updates_new_count, series.newChapters),
                        null,
                        actions,
                    )
                }
            }
            if (failed.isNotEmpty()) {
                item(key = "failed") {
                    SectionHeader(stringResource(MR.strings.neiro_updates_failed), failed.sumOf { it.count })
                }
                failures(failed, sources, groups, actions)
            }
            if (skipped.isNotEmpty()) {
                item(key = "skipped") {
                    SectionHeader(stringResource(MR.strings.neiro_updates_skipped), skipped.sumOf { it.series.size })
                }
                skips(skipped, groups, actions)
            }
            if (pending.isNotEmpty()) {
                item(key = "pending") {
                    SectionHeader(stringResource(MR.strings.neiro_updates_not_checked), pending.size)
                }
                items(pending, key = { "pending-${it.mangaId}" }) { SeriesRow(it, null, null, actions) }
            }
            if (new.isEmpty() && failed.isEmpty() && skipped.isEmpty() && pending.isEmpty()) {
                empty(MR.strings.information_no_recent)
            }
        }
    }
}
