package neiro.track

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
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.presentation.more.settings.PreferenceScaffold
import eu.kanade.presentation.more.settings.screen.SearchableSettings
import eu.kanade.presentation.more.settings.widget.BasePreferenceWidget
import eu.kanade.presentation.more.settings.widget.MultiSelectListPreferenceDialog
import eu.kanade.presentation.more.settings.widget.PrefsHorizontalPadding
import eu.kanade.presentation.more.settings.widget.TextPreferenceWidget
import eu.kanade.presentation.more.settings.widget.TrailingWidgetBuffer
import eu.kanade.tachiyomi.data.track.Tracker
import mihon.app.di.appGraph
import mihon.core.metro.metroGraph
import mihon.core.navigation.LocalBackButtonVisibility
import mihon.core.navigation.LocalNavigator
import neiro.look.LinearProgressIndicator
import neiro.look.Switch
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

/** The two answers and Ask to track, first on the page once both are there, and what is to be fetched for the first. */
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
        Preference.PreferenceItem.CustomPreference(stringResource(MR.strings.neiro_refresh_metadata)) {
            RefreshMetadataRow()
        },
        Preference.PreferenceItem.CustomPreference(stringResource(MR.strings.neiro_match_mangabaka)) {
            MatchMangaBakaRow()
        },
    )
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
        if (off.isNotEmpty()) graph.autoTracking.trackLibrary(off, false)
        if (on.isNotEmpty()) graph.autoTracking.trackLibrary(on, true)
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
private fun RefreshMetadataRow() {
    val context = LocalContext.current
    val refresh = remember { context.metroGraph<AutoTrackingGraph>().metadataRefresh }
    val run by refresh.run.collectAsState(null)
    val count by refresh.count.collectAsState(0)
    RefreshMetadataRow(count, run, refresh::start, refresh::cancel)
}

/** Has the details of [count] series fetched, or says how far that is: the [run]. Nothing while there are none. */
@Composable
internal fun RefreshMetadataRow(count: Int, run: RefreshRun?, onStart: () -> Unit, onCancel: () -> Unit) {
    if (run == null && count == 0) return
    BasePreferenceWidget(
        title = stringResource(MR.strings.neiro_refresh_metadata),
        subcomponent = {
            if (run != null) {
                Does(stringResource(MR.strings.neiro_track_progress, run.done, run.total), run.done, run.total)
            } else {
                Does(pluralStringResource(MR.plurals.neiro_tracking_unlinked, count, count))
            }
        },
        onClick = onStart.takeIf { run == null },
        widget = run?.let {
            {
                // Its words end where the other rows do
                TextButton(onClick = onCancel, modifier = Modifier.offset(x = 12.dp)) {
                    Text(stringResource(MR.strings.action_cancel))
                }
            }
        },
    )
}

@Composable
private fun MatchMangaBakaRow() {
    val context = LocalContext.current
    val graph = remember { context.metroGraph<AutoTrackingGraph>() }
    val answers = graph.trackingAnswers
    val matches by answers.matches.collectAsState(remember { answers.matchesWithMangaBaka() })
    val run by graph.autoTracking.libraryRun.collectAsState(null)
    val matched by graph.matchedLinks.count.collectAsState(null)
    MatchMangaBakaRow(matches == true, run?.takeUnless { it.isOver }, matched, graph.autoTracking::matchWithMangaBaka)
}

/** Whether MangaBaka may be asked, and under it what it does: the [run], else how many series it found ([matched]), if known. */
@Composable
internal fun MatchMangaBakaRow(isOn: Boolean, run: LibraryRun?, matched: Int?, onChange: (Boolean) -> Unit) {
    val does = when {
        !isOn || (matched == 0 && run == null) -> null

        run != null -> stringResource(MR.strings.neiro_track_progress, run.done, run.total)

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
        subcomponent = does?.let { { Does(it, run?.done, run?.total ?: 0) } },
        icon = { MangaBakaFace(40.dp) },
        onClick = { onChange(!isOn) },
        widget = { Switch(isOn, onCheckedChange = null, Modifier.padding(start = TrailingWidgetBuffer)) },
    )
}

/** What a row does, under its title, with a line for how much is [done] of [total]. */
@Composable
private fun Does(text: String, done: Int? = null, total: Int = 0) {
    val sides = Modifier.padding(horizontal = PrefsHorizontalPadding)
    Text(text, sides.secondaryItemAlpha(), style = MaterialTheme.typography.bodySmall)
    if (done == null) return
    LinearProgressIndicator(
        { done / total.toFloat() },
        sides.padding(top = 8.dp).fillMaxWidth().clearAndSetSemantics {},
    )
}
