package neiro.track

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import dev.icerock.moko.resources.StringResource
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.presentation.more.settings.PreferenceScaffold
import eu.kanade.presentation.more.settings.screen.SearchableSettings
import eu.kanade.presentation.more.settings.widget.BasePreferenceWidget
import eu.kanade.presentation.more.settings.widget.MultiSelectListPreferenceDialog
import eu.kanade.presentation.more.settings.widget.PrefsHorizontalPadding
import eu.kanade.presentation.more.settings.widget.TextPreferenceWidget
import eu.kanade.presentation.more.settings.widget.TrailingWidgetBuffer
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.util.system.toast
import mihon.app.di.appGraph
import mihon.core.metro.metroGraph
import mihon.core.navigation.LocalBackButtonVisibility
import mihon.core.navigation.LocalNavigator
import neiro.look.AlertDialog
import neiro.look.LinearProgressIndicator
import neiro.look.Switch
import neiro.look.dotted
import neiro.look.lookColors
import neiro.settings.MarkNewSettingsSeen
import neiro.settings.SettingsPage
import neiro.setup.Centred
import neiro.setup.StartButton
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.TextButton
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.secondaryItemAlpha
import tachiyomi.core.common.preference.Preference as PreferenceData

/** Mihon's page of the trackers, [screen]. While something is to be asked, Continue at its foot and Back lead there. */
@Composable
fun TrackingSettings(screen: SearchableSettings) {
    val navigator = LocalNavigator.current
    val isAsking = rememberTracking().isAsking
    val ask = { navigator.push(TrackingQuestionsRoute) }
    val leave: () -> Unit = { if (isAsking) ask() else navigator.pop() }
    BackHandler(enabled = isAsking, onBack = ask)
    // The new settings are here once all is answered
    if (!isAsking) MarkNewSettingsSeen(SettingsPage.TRACKING)
    Column(Modifier.fillMaxSize().background(lookColors.bg)) {
        val clearOfFoot = Modifier.consumeWindowInsets(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
        Box(Modifier.weight(1f).then(if (isAsking) clearOfFoot else Modifier)) {
            PreferenceScaffold(
                titleRes = screen.getTitleRes(),
                actions = { with(screen) { AppBarAction() } },
                onBackPressed = leave.takeIf { LocalBackButtonVisibility.current },
                itemsProvider = { screen.getPreferences() },
            )
        }
        if (isAsking) {
            Centred(Modifier.navigationBarsPadding()) {
                StartButton(stringResource(MR.strings.neiro_home_continue), onClick = ask)
            }
        }
    }
}

/** The two answers and Ask to track, first on the page once both are there, and the scan of the library. */
@Composable
fun trackingPreferences(): Array<Preference> {
    val tracking = rememberTracking()
    if (tracking.own.isEmpty() || tracking.isAsking) return emptyArray()
    return arrayOf(
        Preference.PreferenceItem.CustomPreference(stringResource(MR.strings.neiro_track_library)) {
            TrackLibraryRow(tracking.own)
        },
        Preference.PreferenceItem.SwitchPreference(
            preference = tracking.asksToTrack,
            title = stringResource(MR.strings.neiro_tracking_ask_to_track),
        ),
        Preference.PreferenceItem.CustomPreference(stringResource(MR.strings.neiro_scan_library)) {
            ScanLibraryRow()
        },
        Preference.PreferenceItem.CustomPreference(stringResource(MR.strings.neiro_match_mangabaka)) {
            MatchMangaBakaRow()
        },
    )
}

/** What the row of [tracker] says in place of the user's name while its site has a check for him, null without one. */
@Composable
fun checkWords(tracker: Tracker): String? {
    if (tracker !is AnimePlanet) return null
    val needsCheck by remember(tracker) { tracker.needsCheckFlow }.collectAsState(tracker.needsCheck)
    return if (needsCheck) stringResource(MR.strings.neiro_tracking_check) else null
}

/**
 * While the site of [tracker] has a check for the user, asks whether to open it or to log out, and returns true: in place
 * of Mihon's question.
 */
@Composable
fun checkDialog(tracker: Tracker, onDismissRequest: () -> Unit): Boolean {
    // What he is asked stays, also when the check goes away meanwhile
    val needsCheck = remember(tracker) { tracker is AnimePlanet && tracker.needsCheck }
    if (!needsCheck) return false
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(tracker.name) },
        text = { Text(stringResource(MR.strings.neiro_tracking_check)) },
        dismissButton = {
            TextButton(
                onClick = {
                    tracker.logout()
                    onDismissRequest()
                    context.toast(MR.strings.logout_success)
                },
            ) { Text(stringResource(MR.strings.logout)) }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onDismissRequest()
                    context.startActivity(AnimePlanetLoginActivity.newIntent(context))
                },
            ) { Text(stringResource(MR.strings.neiro_explorer_open)) }
        },
    )
    return true
}

/** Opens the site of [tracker] if that has a check for the user, and returns whether it has. */
fun openCheck(context: Context, tracker: AnimePlanet): Boolean {
    if (!tracker.needsCheck) return false
    context.startActivity(AnimePlanetLoginActivity.newIntent(context))
    return true
}

/** The user's [own] trackers, whether something is to be asked about them, and whether he is asked about each series. */
private class Tracking(val own: List<Tracker>, val isAsking: Boolean, val asksToTrack: PreferenceData<Boolean>)

@Composable
private fun rememberTracking(): Tracking {
    val context = LocalContext.current
    val answers = remember { context.metroGraph<AutoTrackingGraph>().trackingAnswers }
    val trackers = remember { context.appGraph.trackerManager }
    val loggedIn by remember { trackers.loggedInTrackersFlow() }.collectAsState(trackers.loggedInTrackers())
    val open by answers.open.collectAsState(null)
    // Of the same moment
    return remember(loggedIn, open) { Tracking(answers.ownTrackers(), answers.openNow().isAny, answers.asksToTrack) }
}

@Composable
private fun TrackLibraryRow(own: List<Tracker>) {
    val context = LocalContext.current
    val graph = remember { context.metroGraph<AutoTrackingGraph>() }
    val trackedOn by graph.trackingAnswers.trackedOn.collectAsState(remember { graph.trackingAnswers.trackedOn() })
    TrackLibraryRow(own.associate { it.id to it.name }, trackedOn) { ticked ->
        val (on, off) = own.map { it.id }.filter { (it in ticked) != (it in trackedOn) }.partition { it in ticked }
        if (off.isNotEmpty()) graph.libraryScan.trackLibrary(off, false)
        if (on.isNotEmpty()) graph.libraryScan.trackLibrary(on, true)
    }
}

/** The library is tracked on those of the trackers [names] that are [ticked]. */
@Composable
internal fun TrackLibraryRow(names: Map<Long, String>, ticked: Set<Long>, onTicked: (Set<Long>) -> Unit) {
    var isOpen by remember { mutableStateOf(false) }
    val title = stringResource(MR.strings.neiro_track_library)
    TextPreferenceWidget(
        title = title,
        subtitle = names.filterKeys { it in ticked }.values.joinToString().ifEmpty { stringResource(MR.strings.none) },
        onPreferenceClick = { isOpen = true },
    )
    if (!isOpen) return
    MultiSelectListPreferenceDialog(
        title = title,
        values = ticked,
        entries = names,
        onValuesChange = onTicked,
        onDismissRequest = { isOpen = false },
    )
}

@Composable
private fun ScanLibraryRow() {
    val context = LocalContext.current
    val graph = remember { context.metroGraph<AutoTrackingGraph>() }
    val scan = graph.libraryScan
    val navigator = LocalNavigator.current
    val open = { navigator.push(TrackPageRoute()) }
    val state by scan.state.collectAsState(null)
    val count by graph.untracked.count.collectAsState(null)
    ScanLibraryRow(
        state = state,
        untracked = count,
        onStart = {
            scan.start()
            open()
        },
        onCancel = scan::cancel,
        onOpen = open,
    )
}

/**
 * Has the library scanned, and says how that stands: the [state], or before the first that [untracked] series are on no
 * tracker. Both are null until they are known. [onOpen] shows what came of it.
 */
@Composable
internal fun ScanLibraryRow(
    state: ScanState?,
    untracked: Int?,
    onStart: () -> Unit,
    onCancel: () -> Unit,
    onOpen: () -> Unit,
) {
    val running = state as? ScanState.Running
    val words = when (state) {
        is ScanState.Running -> {
            val count = stringResource(MR.strings.neiro_track_progress, state.done, state.total)
            if (state.waitsFor == null) count else listOf(scanWords(state), count).dotted()
        }

        is ScanState.Over -> scanWords(state, tracked = MR.strings.neiro_scan_tracked_count)

        ScanState.None -> when (untracked) {
            null -> " "
            0 -> null
            else -> stringResource(MR.strings.neiro_scan_untracked, untracked)
        }

        // Its room, for the moment until it is known
        null -> " "
    }
    BasePreferenceWidget(
        title = stringResource(MR.strings.neiro_scan_library),
        subcomponent = words?.let {
            { Does(it, running?.done, running?.total ?: 0, isStill = running?.waitsFor != null) }
        },
        onClick = if (state == ScanState.None) onStart else onOpen.takeIf { state != null },
        widget = {
            // Its words end where the other rows do
            TextButton(
                onClick = if (running == null) onStart else onCancel,
                modifier = Modifier.offset(x = 12.dp),
                enabled = state != null,
            ) {
                val answer = if (running == null) MR.strings.neiro_scan_start else MR.strings.action_cancel
                Text(stringResource(answer))
            }
        },
    )
}

/** What a scan does, or what came of it with so many [tracked], without how far it is. */
@Composable
internal fun scanWords(state: ScanState, tracked: StringResource = MR.strings.neiro_scan_tracked): String =
    when (state) {
        ScanState.None -> ""

        is ScanState.Running -> when (val wait = state.waitsFor) {
            null -> stringResource(MR.strings.neiro_scan_running)
            ScanState.Wait.Connection -> stringResource(MR.strings.neiro_scan_waits_connection)
            is ScanState.Wait.Site -> stringResource(MR.strings.neiro_scan_waits, wait.name)
        }

        is ScanState.Over -> listOfNotNull(
            state.tracked.takeIf { it > 0 }?.let { stringResource(tracked, it) },
            state.ready.takeIf { it > 0 }?.let { stringResource(MR.strings.neiro_scan_ready, it) },
            state.toCheck.takeIf { it > 0 }?.let { stringResource(MR.strings.neiro_scan_to_check, it) },
        ).ifEmpty { listOf(stringResource(MR.strings.neiro_scan_nothing)) }.dotted()
    }

@Composable
private fun MatchMangaBakaRow() {
    val context = LocalContext.current
    val graph = remember { context.metroGraph<AutoTrackingGraph>() }
    val answers = graph.trackingAnswers
    val matches by answers.matches.collectAsState(remember { answers.matchesWithMangaBaka() })
    val matched by graph.matchedLinks.count.collectAsState(null)
    MatchMangaBakaRow(matches == true, matched, graph.libraryScan::matchWithMangaBaka)
}

/** Whether MangaBaka may be asked, and under it how many series it found ([matched]), if known. */
@Composable
internal fun MatchMangaBakaRow(isOn: Boolean, matched: Int?, onChange: (Boolean) -> Unit) {
    val does = when {
        !isOn || matched == 0 -> null

        // Its room, for the moment until it is known
        matched == null -> " "

        else -> pluralStringResource(MR.plurals.neiro_matched_series, matched, matched)
    }
    BasePreferenceWidget(
        modifier = Modifier.semantics {
            role = Role.Switch
            toggleableState = ToggleableState(isOn)
        },
        title = stringResource(MR.strings.neiro_match_mangabaka),
        subcomponent = does?.let { { Does(it) } },
        icon = { MangaBakaFace(40.dp) },
        onClick = { onChange(!isOn) },
        widget = { Switch(isOn, onCheckedChange = null, Modifier.padding(start = TrailingWidgetBuffer)) },
    )
}

/** What a row does, under its title, with a line for how much is [done] of [total], [isStill] while that waits. */
@Composable
private fun Does(text: String, done: Int? = null, total: Int = 0, isStill: Boolean = false) {
    val sides = Modifier.padding(horizontal = PrefsHorizontalPadding)
    Text(text, sides.secondaryItemAlpha(), style = MaterialTheme.typography.bodySmall)
    if (done == null) return
    LinearProgressIndicator(
        { done / total.coerceAtLeast(1).toFloat() },
        sides.padding(top = 8.dp).fillMaxWidth().clearAndSetSemantics {},
        isStill = isStill,
    )
}
