package neiro.setup

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.result.LocalResultEventBus
import androidx.navigation3.runtime.result.ResultEventBus
import eu.kanade.presentation.more.settings.Preference.PreferenceItem.TrackerPreference
import eu.kanade.tachiyomi.ui.home.TabEvent
import eu.kanade.tachiyomi.ui.main.MainActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mihon.core.metro.metroGraph
import mihon.core.navigation.Navigator
import neiro.look.AlertDialog
import neiro.look.appLook
import neiro.look.dotted
import neiro.look.lookColors
import neiro.track.TrackerLogo
import neiro.track.trackersWithLogin
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.TextButton
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import java.time.LocalDateTime
import kotlin.math.roundToInt

/**
 * The page over the whole app from the start of a restore until its end was seen. Under it the app is back at its root
 * and draws nothing ([neiro.home.neiroHome]).
 */
@Composable
fun RestoreHost(navigator: Navigator, resultEventBus: ResultEventBus, modifier: Modifier) {
    val context = LocalContext.current
    val restore = remember { Restore.instance }
    val stage by restore.stage.collectAsStateWithLifecycle()
    val isOpen = stage != RestoreStage.NONE
    var wasOpen by rememberSaveable { mutableStateOf(isOpen) }
    LaunchedEffect(isOpen) {
        if (isOpen) (context as? MainActivity)?.ready = true
        if (isOpen && !wasOpen) navigator.popToRoot()
        if (!isOpen && wasOpen) RestoreIntents.goOn(context)
        wasOpen = isOpen
    }
    // On its way out it stays as it was
    var shown by remember { mutableStateOf(stage) }
    if (isOpen) shown = stage
    AnimatedVisibility(
        visible = isOpen,
        modifier = modifier,
        enter = EnterTransition.None,
        exit = slideOutVertically(tween(420, easing = FastOutSlowInEasing)) { -it },
    ) {
        CompositionLocalProvider(LocalResultEventBus provides resultEventBus) {
            RestorePage(shown, restore, resultEventBus)
        }
    }
}

@Composable
private fun RestorePage(stage: RestoreStage, restore: Restore, resultEventBus: ResultEventBus) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val setup = remember { Setup.instance }
    // As it was when the page came, or its last button would change on its way out
    val isFirst = remember { setup.stage.value != SetupStage.DONE }
    val progress by restore.progress.collectAsStateWithLifecycle()
    val reason by restore.reason.collectAsStateWithLifecycle()
    val made by restore.made.collectAsStateWithLifecycle(null)
    val hasEnded = stage != RestoreStage.RUNNING
    val series by produceState<Int?>(null, hasEnded) { if (hasEnded) restore.series.collect { value = it } }
    val folder = remember { context.metroGraph<SetupGraph>().otherFolder }
    var offered by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(stage) {
        offered = if (stage == RestoreStage.RESTORED) withContext(Dispatchers.IO) { folder.offered() } else null
    }
    val leave: () -> Unit = {
        when {
            !isFirst -> {
                resultEventBus.sendResult<TabEvent>(result = TabEvent.Library())
                restore.seen()
            }

            // Back to the first screen
            stage == RestoreStage.STOPPED -> restore.seen()

            else -> {
                if (series == 0) resultEventBus.sendResult<TabEvent>(result = TabEvent.Browse())
                setup.finish()
                scope.launch {
                    // Or the first screen shows once more
                    val _ = setup.stage.first { it == SetupStage.DONE }
                    restore.seen()
                }
            }
        }
    }
    BackHandler {
        if (hasEnded) leave() else (context as? Activity)?.moveTaskToBack(true)
    }
    RestorePage(
        stage = stage,
        progress = progress,
        made = made,
        series = series,
        reason = reason,
        // Where to migrate from is another page; Browse says so too
        needs = if (stage != RestoreStage.RESTORED) {
            emptyList()
        } else {
            currentNeeds().filter { it is Need.NotRestored || (it.isAboutSources && it !is Need.Elsewhere) }
                .sortedBy { it !is Need.NotRestored }
        },
        loggedOut = if (stage == RestoreStage.RESTORED) loggedOut() else emptyList(),
        offered = offered,
        isFirst = isFirst,
        actions = RestoreActions(
            onCancel = restore::cancel,
            onAgain = restore::again,
            onUseFolder = {
                offered = null
                folder.use()
            },
            onLeave = leave,
        ),
    )
}

/** The trackers that are logged out and were used, each with its way to log in, which comes back to this page. */
@Composable
private fun loggedOut(): List<TrackerPreference> {
    val lost = currentNeeds().firstNotNullOfOrNull { (it as? Need.LoggedOut)?.trackers } ?: return emptyList()
    return trackersWithLogin().filter { one -> lost.any { it.id == one.tracker.id } }
}

internal class RestoreActions(
    val onCancel: () -> Unit,
    val onAgain: () -> Unit,
    val onUseFolder: () -> Unit,
    val onLeave: () -> Unit,
)

/**
 * A restore at a [stage] that isn't NONE: [progress] of the backup [made] then while it runs; then how many [series] there are or the [reason] it
 * stopped, what it left to do ([needs]), the trackers whose login didn't come along ([loggedOut]) and the name of the app whose
 * folder is [offered]. In setup ([isFirst]) its end is setup's too.
 */
@Composable
internal fun RestorePage(
    stage: RestoreStage,
    progress: RestoreProgress,
    made: LocalDateTime?,
    series: Int?,
    reason: String?,
    needs: List<Need>,
    loggedOut: List<TrackerPreference>,
    offered: String?,
    isFirst: Boolean,
    actions: RestoreActions,
) {
    // It goes on in steps of many series, so what is shown catches up with it
    val share by animateFloatAsState(
        targetValue = if (stage == RestoreStage.RESTORED) 1f else progress.share,
        animationSpec = tween(1_200),
        label = "restore",
    )
    val said = stringResource(
        when (stage) {
            RestoreStage.RESTORED -> MR.strings.neiro_restore_done
            RestoreStage.STOPPED -> MR.strings.neiro_restore_stopped
            else -> MR.strings.restoring_backup
        },
    )
    val isRunning = stage == RestoreStage.RUNNING
    SetupFrame(
        most = 0.62f,
        done = share,
        // TalkBack says it once and again when it ends, the percentage only when asked
        modifier = Modifier.semantics { paneTitle = said },
        rest = {
            val percent = (share * 100).roundToInt()
            appLook.title(
                if (isRunning && percent > 0) stringResource(MR.strings.neiro_restore_running, percent) else said,
                Modifier.padding(start = appLook.margin, end = appLook.margin, top = 12.dp).then(
                    if (isRunning) {
                        Modifier.clearAndSetSemantics {
                            contentDescription = said
                            progressBarRangeInfo = ProgressBarRangeInfo(progress.share, 0f..1f)
                        }
                    } else {
                        Modifier
                    },
                ),
                onOneLine = false,
            )
            val line = when {
                isRunning -> listOfNotNull(
                    made?.let { madeText(it) },
                    progress.minutesLeft?.let { stringResource(MR.strings.neiro_restore_left, it) },
                ).dotted()

                reason != null && stage == RestoreStage.STOPPED -> reason

                series == null || series == 0 -> null

                else -> pluralStringResource(MR.plurals.neiro_restore_series, series, series)
            }
            Text(
                // Its room stays, so the picture doesn't jump
                text = line.orEmpty(),
                modifier = Modifier.padding(horizontal = appLook.margin),
                color = lookColors.mid,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            AnimatedVisibility(stage == RestoreStage.RESTORED) {
                Column(Modifier.padding(top = 4.dp)) {
                    needs.forEach { NeedLine(it) }
                    loggedOut.forEach {
                        ActionLine(
                            text = stringResource(MR.strings.neiro_logged_out, it.tracker.name),
                            action = stringResource(MR.strings.neiro_not_tracked_log_in),
                            onClick = it.login,
                            leading = { TrackerLogo(it.tracker, 32.dp, Modifier.clearAndSetSemantics {}) },
                        )
                    }
                    if (offered != null) {
                        ActionLine(
                            text = stringResource(MR.strings.neiro_restore_same_folder, offered),
                            action = stringResource(MR.strings.neiro_restore_use),
                            onClick = actions.onUseFolder,
                        )
                    }
                    if (isFirst) LibraryChoices()
                }
            }
        },
        foot = {
            when (stage) {
                RestoreStage.RESTORED -> StartButton(
                    stringResource(
                        if (isFirst) MR.strings.neiro_setup_start else MR.strings.neiro_restore_open_library,
                    ),
                    onClick = actions.onLeave,
                )

                RestoreStage.STOPPED -> {
                    StartButton(stringResource(MR.strings.neiro_restore_again), onClick = actions.onAgain)
                    SecondButton(
                        stringResource(
                            if (isFirst) MR.strings.neiro_restore_back else MR.strings.neiro_restore_open_library,
                        ),
                        onClick = actions.onLeave,
                    )
                }

                else -> CancelButton(actions.onCancel)
            }
        },
    )
}

@Composable
private fun CancelButton(onCancel: () -> Unit) {
    var isAsking by rememberSaveable { mutableStateOf(false) }
    TextButton(
        onClick = { isAsking = true },
        modifier = Modifier.padding(start = appLook.margin - 12.dp, top = 12.dp).heightIn(min = 48.dp),
    ) {
        Text(stringResource(MR.strings.action_cancel), style = MaterialTheme.typography.titleMedium)
    }
    if (!isAsking) return
    AlertDialog(
        onDismissRequest = { isAsking = false },
        title = { Text(stringResource(MR.strings.neiro_restore_ask_cancel)) },
        confirmButton = {
            TextButton(onClick = onCancel) { Text(stringResource(MR.strings.neiro_restore_cancel)) }
        },
        dismissButton = {
            TextButton(onClick = { isAsking = false }) { Text(stringResource(MR.strings.neiro_restore_keep_going)) }
        },
    )
}
