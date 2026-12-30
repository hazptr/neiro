package neiro.setup

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.icerock.moko.resources.StringResource
import eu.kanade.presentation.more.settings.screen.SettingsTrackingScreen
import eu.kanade.presentation.more.settings.screen.openSettings
import eu.kanade.presentation.more.settings.widget.TextPreferenceWidget
import eu.kanade.tachiyomi.util.storage.getUriCompat
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.delay
import mihon.core.metro.metroGraph
import mihon.core.navigation.LocalNavigator
import mihon.presentation.core.util.isTabletUi
import neiro.browse.AddStoreDialog
import neiro.browse.MigrateSourcesRoute
import neiro.downloads.DownloadLocation
import neiro.explorer.DownloadsExplorerRoute
import neiro.look.AlertDialog
import neiro.look.LinearProgressIndicator
import neiro.look.appLook
import neiro.look.dotted
import neiro.look.lookColors
import neiro.oldmusic.OldMusicGraph
import neiro.oldmusic.OldMusicLine
import neiro.oldmusic.action
import neiro.oldmusic.oldMusicText
import neiro.oldmusic.settle
import neiro.track.AutoTrackingGraph
import neiro.track.MANGABAKA
import neiro.track.MangaBakaFace
import neiro.track.TrackingQuestionsRoute
import neiro.updates.LibraryUpdatesRoute
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.TextButton
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import java.io.File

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
    val tracking = remember { context.metroGraph<AutoTrackingGraph>() }
    var addStore by remember { mutableStateOf(false) }
    var notMoved by remember { mutableStateOf<Need.NotMoved?>(null) }
    var details by remember { mutableStateOf<FileProblem?>(null) }

    if (addStore) AddStoreDialog(onDismissRequest = { addStore = false })
    details?.let {
        FileProblemDialog(it) {
            details = null
            graph.restore.problemSeen()
        }
    }
    notMoved?.let { NotMovedDialog(it) { notMoved = null } }
    return {
        when (need) {
            null -> Unit

            is Need.BadFile -> details = need.problem

            is Need.Getting -> graph.missingSources.cancel()

            is Need.Updating -> navigator.push(LibraryUpdatesRoute)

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

            Need.FolderGone -> DownloadLocation.choose(graph.restore.startFolder())

            Need.NoSpace -> navigator.push(DownloadsExplorerRoute())

            is Need.Moving -> DownloadLocation.graph().ownDownloads.cancel()

            is Need.NotMoved -> notMoved = need

            is Need.OldMusic -> context.metroGraph<OldMusicGraph>().oldMusic.settle(need.line)

            is Need.LoggedOut, is Need.Matching -> navigator.openSettings(SettingsTrackingScreen, isTabletUi)

            is Need.Matched -> {
                navigator.openSettings(SettingsTrackingScreen, isTabletUi)
                tracking.autoTracking.forgetLibraryRun()
            }

            Need.Tracking -> navigator.push(TrackingQuestionsRoute)

            is Need.Unlinked -> tracking.metadataRefresh.start()

            is Need.Refreshing -> tracking.metadataRefresh.cancel()

            is Need.Refreshed -> {
                navigator.openSettings(SettingsTrackingScreen, isTabletUi)
                tracking.metadataRefresh.forget()
            }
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

/** Settles a [need] in one tap: what it is, and what that does. TalkBack says it as it appears when it [isSaid]. */
@Composable
internal fun NeedLine(need: Need, modifier: Modifier = Modifier, isSaid: Boolean = false) {
    val settle = settling(need)
    val context = LocalContext.current
    val oldMusic = (need as? Need.OldMusic)?.line
    val notNow: (() -> Unit)? = when {
        oldMusic is OldMusicLine.Ask -> {
            { context.metroGraph<OldMusicGraph>().oldMusic.notNow() }
        }

        need is Need.Unlinked -> {
            { context.metroGraph<AutoTrackingGraph>().metadataRefresh.notNow() }
        }

        else -> null
    }
    if (notNow != null) {
        QuestionLine(
            question = needText(need),
            no = stringResource(MR.strings.action_not_now),
            onNo = notNow,
            yes = stringResource(need.action),
            onYes = settle,
            modifier = modifier,
        )
        return
    }
    if (need is Need.Matched || need is Need.Refreshed) ForgetsOnceSeen(need)
    val isMatching = need is Need.Matching || need is Need.Matched
    ActionLine(
        text = needText(need),
        action = stringResource(need.action),
        onClick = settle,
        modifier = modifier,
        // TalkBack says that it began, not each number
        running = when {
            oldMusic != null -> stringResource(MR.strings.neiro_old_music_running)
            need is Need.Matching -> stringResource(MR.strings.neiro_tracking_searching, MANGABAKA)
            need is Need.Refreshing -> stringResource(MR.strings.neiro_refreshing_metadata)
            need is Need.Matched || need is Need.Refreshed -> needText(need)
            else -> null
        },
        share = need.share,
        isSaid = isSaid,
        leading = if (isMatching) {
            { MangaBakaFace(24.dp) }
        } else {
            null
        },
    )
}

/** The line about [need] was on screen long enough to be read: it goes. Else it is there again another time. */
@Composable
private fun ForgetsOnceSeen(need: Need) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val accessibility = LocalAccessibilityManager.current
    LaunchedEffect(need, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            delay(
                accessibility?.calculateRecommendedTimeoutMillis(SEEN_MS, containsText = true, containsControls = true)
                    ?: SEEN_MS,
            )
            val tracking = context.metroGraph<AutoTrackingGraph>()
            if (need is Need.Refreshed) tracking.metadataRefresh.forget() else tracking.autoTracking.forgetLibraryRun()
        }
    }
}

private const val SEEN_MS = 6_000L

/**
 * One line of [text] and what a tap does, if anything; the [action] goes under a text it doesn't fit beside. [running] is
 * what TalkBack says in its place, [share] how much of it is done. With [isSaid] TalkBack says the line as it changes.
 */
@Composable
internal fun ActionLine(
    text: String,
    action: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    running: String? = null,
    share: Float? = null,
    isSaid: Boolean = false,
    leading: (@Composable () -> Unit)? = null,
) {
    Box(
        modifier = modifier.fillMaxWidth()
            .then(
                if (action != null) {
                    Modifier.clickable(role = Role.Button, onClick = onClick)
                } else {
                    Modifier.semantics(mergeDescendants = true) {}
                },
            )
            .then(if (isSaid) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier),
        contentAlignment = Alignment.BottomStart,
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .padding(horizontal = appLook.margin, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.Center,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.padding(end = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                leading?.invoke()
                Text(
                    text = text,
                    modifier = if (running == null) {
                        Modifier
                    } else {
                        Modifier.clearAndSetSemantics {
                            contentDescription = running
                            liveRegion = LiveRegionMode.Polite
                        }
                    },
                    color = lookColors.ink,
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
            action?.let { Answer(it, lookColors.accent) }
        }
        if (share != null) {
            Box(if (isSaid) Modifier.clearAndSetSemantics {} else Modifier) {
                LinearProgressIndicator({ share }, Modifier.fillMaxWidth().padding(horizontal = appLook.margin))
            }
        }
    }
}

/** The move of the downloads to the folder picked, in the settings it was picked in. */
@Composable
fun DownloadsMoveLine() {
    currentNeeds().firstOrNull {
        it is Need.Moving || it is Need.NotMoved || it is Need.FolderGone
    }?.let { NeedLine(it) }
}

/** Downloads wait until they are moved, or the folder is given up. */
@Composable
private fun NotMovedDialog(need: Need.NotMoved, onDismissRequest: () -> Unit) {
    val context = LocalContext.current
    val ownDownloads = remember { DownloadLocation.graph().ownDownloads }
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(needText(need)) },
        text = need.space?.let {
            {
                val space = stringResource(MR.strings.neiro_old_music_space)
                Text(listOf(space, Formatter.formatShortFileSize(context, it)).dotted())
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onDismissRequest()
                    ownDownloads.start()
                },
            ) { Text(stringResource(MR.strings.action_retry)) }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    onDismissRequest()
                    ownDownloads.cancel()
                },
            ) { Text(stringResource(MR.strings.neiro_storage_keep)) }
        },
    )
}

/** How high the line over the tabs is, 0 while there is none: the result pill goes over it. */
internal val needLineHeight = mutableIntStateOf(0)

/** The [NeedLine] over the tabs. */
@Composable
internal fun NeedLineOverTabs(need: Need, modifier: Modifier = Modifier) {
    DisposableEffect(Unit) { onDispose { needLineHeight.intValue = 0 } }
    NeedLine(need, Modifier.onSizeChanged { needLineHeight.intValue = it.height }.then(modifier))
}

/** A [question] with two answers, which go under it when they don't fit beside it. */
@Composable
private fun QuestionLine(
    question: String,
    no: String,
    onNo: () -> Unit,
    yes: String,
    onYes: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FlowRow(
        modifier = modifier.fillMaxWidth().padding(start = appLook.margin, end = appLook.margin - 12.dp),
        horizontalArrangement = Arrangement.End,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = question,
            modifier = Modifier.weight(1f).widthIn(min = 168.dp).padding(vertical = 6.dp),
            color = lookColors.ink,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Row {
            listOf(
                Triple(no, lookColors.mid, onNo),
                Triple(yes, lookColors.accent, onYes),
            ).forEach { (text, color, onClick) ->
                Box(
                    modifier = Modifier
                        .clickable(role = Role.Button, onClick = onClick)
                        .defaultMinSize(48.dp, 48.dp)
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Answer(text, color)
                }
            }
        }
    }
}

@Composable
internal fun Answer(text: String, color: Color) = Text(
    text = text,
    color = color,
    style = MaterialTheme.typography.titleSmall,
    fontWeight = FontWeight.Bold,
    maxLines = 1,
)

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
    is Need.BadFile -> stringResource(need.problem.kind.title)

    is Need.Getting -> stringResource(MR.strings.neiro_sources_getting, need.done, need.total)

    is Need.Updating -> listOf(
        stringResource(MR.strings.neiro_updates_running),
        stringResource(MR.strings.neiro_updates_progress, need.done, need.total),
    ).dotted()

    Need.Unreachable -> stringResource(MR.strings.neiro_sources_unreachable)

    is Need.NotAllowed -> stringResource(MR.strings.neiro_sources_not_allowed)

    is Need.Missing -> missing(need.sources)

    is Need.NoStore -> missing(need.sources)

    is Need.NotDownloaded -> stringResource(MR.strings.neiro_sources_not_downloaded, need.sources.size)

    is Need.Elsewhere -> stringResource(MR.strings.neiro_sources_elsewhere, need.sources.size)

    is Need.NotRestored -> stringResource(MR.strings.neiro_restore_failed, need.count)

    Need.FolderGone -> stringResource(MR.strings.neiro_old_music_lost)

    Need.NoSpace -> stringResource(MR.strings.neiro_old_music_space)

    is Need.Moving -> stringResource(MR.strings.neiro_migration_moving)

    is Need.NotMoved -> stringResource(MR.strings.neiro_storage_not_moved)

    is Need.OldMusic -> oldMusicText(need.line)

    is Need.LoggedOut ->
        pluralStringResource(MR.plurals.neiro_setup_logged_out, need.trackers, need.trackers)

    is Need.Matching -> listOf(
        stringResource(MR.strings.neiro_tracking_searching, MANGABAKA),
        stringResource(MR.strings.neiro_track_progress, need.done, need.total),
    ).dotted()

    is Need.Matched -> stringResource(MR.strings.neiro_matched_mangabaka, need.count, need.total)

    Need.Tracking -> stringResource(MR.strings.pref_category_tracking)

    is Need.Unlinked -> pluralStringResource(MR.plurals.neiro_tracking_unlinked, need.count, need.count)

    is Need.Refreshing -> listOf(
        stringResource(MR.strings.neiro_refreshing_metadata),
        stringResource(MR.strings.neiro_track_progress, need.done, need.total),
    ).dotted()

    is Need.Refreshed -> stringResource(MR.strings.neiro_tracking_refreshed, need.found, need.total)
}

@Composable
private fun missing(sources: List<Long>): String =
    pluralStringResource(MR.plurals.neiro_sources_missing, sources.size, sources.size)

private val Need.action: StringResource
    get() = when (this) {
        is Need.Getting, is Need.Moving, is Need.Refreshing -> MR.strings.action_cancel

        is Need.BadFile -> MR.strings.neiro_browse_details

        Need.Unreachable, is Need.NotAllowed, is Need.NotDownloaded -> MR.strings.action_retry

        is Need.Missing -> MR.strings.neiro_sources_get

        is Need.NoStore -> MR.strings.neiro_browse_add_store

        is Need.Elsewhere, is Need.NotRestored, is Need.Updating, is Need.NotMoved,
        is Need.Matching, is Need.Matched, is Need.Refreshed,
        -> MR.strings.neiro_setup_show

        Need.FolderGone -> MR.strings.neiro_setup_choose

        Need.NoSpace -> MR.strings.neiro_explorer_manage

        is Need.OldMusic -> line.action

        is Need.LoggedOut -> MR.strings.login

        Need.Tracking -> MR.strings.neiro_tracking_set_up

        is Need.Unlinked -> MR.strings.action_webview_refresh
    }

private val Need.share: Float?
    get() = when (this) {
        is Need.Moving -> share
        is Need.Getting -> done / total.coerceAtLeast(1).toFloat()
        is Need.Updating -> done / total.coerceAtLeast(1).toFloat()
        is Need.Matching -> done / total.coerceAtLeast(1).toFloat()
        is Need.Refreshing -> done / total.coerceAtLeast(1).toFloat()
        is Need.OldMusic -> (line as? OldMusicLine.Running)?.share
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
