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
import neiro.look.dotted
import neiro.look.lookColors
import neiro.settings.MarkNewSettingsSeen
import neiro.settings.SettingsPage
import neiro.setup.Centred
import neiro.setup.StartButton
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.util.secondaryItemAlpha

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

/** The two answers, first on the page once both are there. */
@Composable
fun trackingPreferences(): Array<Preference> {
    val tracking = rememberTracking()
    if (tracking.own.isEmpty() || tracking.isAsking) return emptyArray()
    return arrayOf(
        Preference.PreferenceItem.CustomPreference(stringResource(MR.strings.neiro_track_library)) {
            TrackLibraryRow(tracking.own)
        },
        Preference.PreferenceItem.CustomPreference(stringResource(MR.strings.neiro_match_mangabaka)) {
            MatchMangaBakaRow()
        },
    )
}

/** The user's [own] trackers, and whether something is to be asked about them. */
private class Tracking(val own: List<Tracker>, val isAsking: Boolean)

@Composable
private fun rememberTracking(): Tracking {
    val context = LocalContext.current
    val answers = remember { context.metroGraph<AutoTrackingGraph>().trackingAnswers }
    val trackers = remember { context.appGraph.trackerManager }
    val loggedIn by remember { trackers.loggedInTrackersFlow() }.collectAsState(trackers.loggedInTrackers())
    val open by answers.open.collectAsState(null)
    // Of the same moment
    return remember(loggedIn, open) { Tracking(answers.ownTrackers(), answers.openNow().isAny) }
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
private fun MatchMangaBakaRow() {
    val context = LocalContext.current
    val graph = remember { context.metroGraph<AutoTrackingGraph>() }
    val answers = graph.trackingAnswers
    val matches by answers.matches.collectAsState(remember { answers.matchesWithMangaBaka() })
    val run by graph.autoTracking.libraryRun.collectAsState(null)
    val matched by graph.matchedLinks.count.collectAsState(null)
    MatchMangaBakaRow(matches == true, run?.takeUnless { it.isOver }, matched, graph.autoTracking::matchWithMangaBaka)
}

/** Whether MangaBaka may be asked, and under it what it does: the [run], else how many series it [matched], if known. */
@Composable
internal fun MatchMangaBakaRow(isOn: Boolean, run: LibraryRun?, matched: Int?, onChange: (Boolean) -> Unit) {
    val does = when {
        !isOn || (matched == 0 && run == null) -> null
        run != null -> listOf(
            stringResource(MR.strings.neiro_matching),
            stringResource(MR.strings.neiro_track_progress, run.done, run.total),
        ).dotted()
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
        subcomponent = does?.let {
            {
                val sides = Modifier.padding(horizontal = PrefsHorizontalPadding)
                Text(it, sides.secondaryItemAlpha(), style = MaterialTheme.typography.bodySmall)
                if (run != null) {
                    LinearProgressIndicator(
                        { run.done / run.total.toFloat() },
                        sides.padding(top = 8.dp).fillMaxWidth().clearAndSetSemantics {},
                    )
                }
            }
        },
        icon = { MangaBakaFace(40.dp) },
        onClick = { onChange(!isOn) },
        widget = { Switch(isOn, onCheckedChange = null, Modifier.padding(start = TrailingWidgetBuffer)) },
    )
}
