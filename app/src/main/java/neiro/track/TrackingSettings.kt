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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.icerock.moko.resources.StringResource
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.presentation.more.settings.Preference.PreferenceItem.CustomPreference
import eu.kanade.presentation.more.settings.Preference.PreferenceItem.TrackerPreference
import eu.kanade.presentation.more.settings.PreferenceScaffold
import eu.kanade.presentation.more.settings.screen.SearchableSettings
import eu.kanade.presentation.more.settings.screen.SettingsTrackingScreen
import eu.kanade.presentation.more.settings.widget.BasePreferenceWidget
import eu.kanade.presentation.more.settings.widget.MultiSelectListPreferenceDialog
import eu.kanade.presentation.more.settings.widget.PrefsHorizontalPadding
import eu.kanade.presentation.more.settings.widget.SwitchPreferenceWidget
import eu.kanade.presentation.more.settings.widget.TextPreferenceWidget
import eu.kanade.tachiyomi.data.track.EnhancedTracker
import eu.kanade.tachiyomi.data.track.Tracker
import eu.kanade.tachiyomi.data.track.mangaupdates.MangaUpdates
import eu.kanade.tachiyomi.util.system.toast
import mihon.app.di.appGraph
import mihon.core.metro.metroGraph
import mihon.core.navigation.LocalBackButtonVisibility
import mihon.core.navigation.LocalNavigator
import neiro.look.AlertDialog
import neiro.look.ChoiceRow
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

/** The page of the trackers, [screen]. While something is to be asked, Continue at its foot and Back lead there. */
@Composable
fun TrackingSettings(screen: SearchableSettings) {
    val navigator = LocalNavigator.current
    val model = trackingSettingsModel()
    val state by model.state.collectAsStateWithLifecycle()
    val isAsking = state.isAsking
    LaunchedEffect(model) { model.opened() }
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
                actions = {},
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

/** The rows of the page, and their dialogs. */
@Composable
fun trackingPreferences(): List<Preference> {
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    val model = trackingSettingsModel()
    val state by model.state.collectAsStateWithLifecycle()
    val open = { navigator.push(TrackPageRoute()) }
    return trackingRows(
        state = state,
        trackers = trackersWithLogin(),
        actions = TrackingSettingsActions(
            onShow = open,
            onAdd = {
                model.add()
                open()
            },
            onAdds = model::setAdds,
            onAddsOn = model::setAddsOn,
            onProgress = model::setProgress,
            onMatched = model::setMatched,
            onCheck = { val _ = (it as? AnimePlanet)?.let { tracker -> openCheck(context, tracker) } },
        ),
    )
}

@Composable
private fun trackingSettingsModel(): TrackingSettingsModel {
    val context = LocalContext.current
    return viewModel {
        context.metroGraph<AutoTrackingGraph>().run {
            TrackingSettingsModel(
                logins,
                trackingAnswers,
                libraryScan,
                trackerAccounts,
                context.appGraph.trackPreferences,
                untracked,
            )
        }
    }
}

/** All trackers, each with what logging in and out does. Mihon's page has them, and its dialogs are drawn by this. */
@Composable
internal fun trackersWithLogin(): List<TrackerPreference> = SettingsTrackingScreen.getMihonPreferences()
    .flatMap { (it as? Preference.PreferenceGroup)?.preferenceItems ?: listOf(it) }
    .filterIsInstance<TrackerPreference>()

/** What a tap on the page does. */
internal class TrackingSettingsActions(
    val onShow: () -> Unit,
    val onAdd: () -> Unit,
    val onAdds: (Boolean) -> Unit,
    val onAddsOn: (Set<Long>) -> Unit,
    val onProgress: (ProgressSent) -> Unit,
    val onMatched: (Boolean) -> Unit,
    val onCheck: (Tracker) -> Unit,
)

/** The page as it is in [state], with [trackers] to log in to. */
@Composable
internal fun trackingRows(
    state: TrackingSettingsState,
    trackers: List<TrackerPreference>,
    actions: TrackingSettingsActions,
): List<Preference> {
    val (servers, sites) = trackers.partition { it.tracker is EnhancedTracker }
    val own = state.own.mapNotNull { one -> sites.find { it.tracker.id == one.id }?.let { one to it } }
    val others = sites.filter { site -> state.own.none { it.id == site.tracker.id } }
        .sortedBy { site -> FIRST.indexOf(site.tracker.id).let { if (it < 0) FIRST.size else it } }
    return buildList {
        own.forEach { (one, door) ->
            add(CustomPreference(one.name) { OwnRow(one, door, onCheck = { actions.onCheck(door.tracker) }) })
        }
        state.toDo?.let { toDo ->
            val words = wordsOf(toDo, state.own.joinToString { it.name })
            add(CustomPreference(words) { ToDoRow(words, toDo, actions) })
        }
        if (own.isNotEmpty()) {
            val rows = settings(state, actions)
            add(Preference.PreferenceGroup(stringResource(MR.strings.label_settings), preferenceItems = rows))
        }
        if (servers.isNotEmpty()) {
            val rows = servers.map { server ->
                val title = stringResource(MR.strings.neiro_tracking_server, server.tracker.name)
                CustomPreference(title) { ServerRow(title, server) }
            }
            add(Preference.PreferenceGroup(stringResource(MR.strings.neiro_tracking_servers), preferenceItems = rows))
        }
        val title = if (own.isEmpty()) MR.strings.neiro_tracking_log_in_to else MR.strings.neiro_tracking_log_in_another
        val rows = others.map { door -> CustomPreference(door.tracker.name) { TrackerRow(door, onClick = door.login) } }
        add(Preference.PreferenceGroup(stringResource(title), preferenceItems = rows))
    }
}

@Composable
private fun settings(state: TrackingSettingsState, actions: TrackingSettingsActions): List<CustomPreference> =
    buildList {
        if (!state.isAsking) {
            add(
                CustomPreference(stringResource(MR.strings.neiro_tracking_auto)) {
                    AddsRow(state.addsOn.isNotEmpty(), state.asks, actions.onAdds)
                },
            )
            if (state.own.size > 1 && state.addsOn.isNotEmpty()) {
                add(
                    CustomPreference(stringResource(MR.strings.neiro_tracking_auto_on)) {
                        AddsOnRow(state.own.associate { it.id to it.name }, state.addsOn, actions.onAddsOn)
                    },
                )
            }
        }
        add(
            CustomPreference(stringResource(MR.strings.neiro_tracking_progress)) {
                ProgressRow(state.progress, actions.onProgress)
            },
        )
        if (!state.isAsking) {
            add(
                CustomPreference(stringResource(MR.strings.neiro_match_mangabaka)) {
                    MatchMangaBakaRow(state.isMatched, actions.onMatched)
                },
            )
        }
    }

/** A tracker of his, which a tap logs out of, also where he is logged out: he may have left it for good. */
@Composable
private fun OwnRow(own: TrackingSettingsState.Own, door: TrackerPreference, onCheck: () -> Unit) = when {
    own.isLost -> TrackerRow(
        door,
        says = stringResource(MR.strings.neiro_tracking_out),
        action = stringResource(MR.strings.neiro_not_tracked_log_in) to door.login,
        onClick = door.logout,
    )

    own.needsCheck -> TrackerRow(
        door,
        says = stringResource(MR.strings.neiro_tracking_check),
        action = stringResource(MR.strings.neiro_explorer_open) to onCheck,
        onClick = door.logout,
    )

    else -> TrackerRow(door, says = own.account, onClick = door.logout)
}

@Composable
private fun TrackerRow(
    door: TrackerPreference,
    onClick: () -> Unit,
    says: String = "",
    action: Pair<String, () -> Unit>? = null,
) = BasePreferenceWidget(
    title = door.tracker.name,
    subcomponent = says.takeIf { it.isNotBlank() }?.let { { Under(it) } },
    icon = { TrackerLogo(door.tracker, LOGO, Modifier.clearAndSetSemantics {}) },
    onClick = onClick,
    widget = action?.let { (words, run) -> { RowAction(words, run) } },
)

/** What a row does at its end. Its words end where those of the other rows do. */
@Composable
private fun RowAction(words: String, onClick: () -> Unit) =
    TextButton(onClick = onClick, modifier = Modifier.offset(x = 12.dp)) { Text(words) }

@Composable
private fun Under(text: String) = Text(
    text,
    Modifier.padding(horizontal = PrefsHorizontalPadding).secondaryItemAlpha(),
    style = MaterialTheme.typography.bodySmall,
)

@Composable
private fun wordsOf(toDo: TrackingSettingsState.ToDo, names: String): String = when (toDo) {
    is TrackingSettingsState.ToDo.Running -> listOf(
        scanWords(toDo.state),
        stringResource(MR.strings.neiro_track_progress, toDo.state.done, toDo.state.total),
    ).dotted()

    is TrackingSettingsState.ToDo.ToCheck ->
        pluralStringResource(MR.plurals.neiro_tracking_to_check, toDo.count, toDo.count)

    is TrackingSettingsState.ToDo.NotOn ->
        pluralStringResource(MR.plurals.neiro_tracking_not_on, toDo.count, toDo.count, names)
}

@Composable
private fun ToDoRow(words: String, toDo: TrackingSettingsState.ToDo, actions: TrackingSettingsActions) {
    val (label, run) = when (toDo) {
        is TrackingSettingsState.ToDo.NotOn -> MR.strings.neiro_tracking_add to actions.onAdd
        else -> MR.strings.neiro_setup_show to actions.onShow
    }
    BasePreferenceWidget(title = words, onClick = run, widget = { RowAction(stringResource(label), run) })
}

@Composable
private fun AddsRow(isOn: Boolean, asks: Boolean, onPick: (Boolean) -> Unit) {
    val title = stringResource(MR.strings.neiro_tracking_auto)
    RowWithDialog(
        title = title,
        value = when {
            !isOn -> stringResource(MR.strings.off)
            asks -> stringResource(MR.strings.neiro_tracking_source_link)
            else -> stringResource(MR.strings.neiro_tracking_source_link_silent)
        },
    ) { close ->
        // What asks nothing isn't among them: a tap on either ends that
        ChoiceDialog(title, addsChoices(), isOn.takeIf { asks || !isOn }, onPick, close)
    }
}

/** Whether new series are added by themselves. */
@Composable
internal fun addsChoices(): List<Choice<Boolean>> = listOf(
    Choice(false, stringResource(MR.strings.off), stringResource(MR.strings.neiro_tracking_auto_off)),
    Choice(
        true,
        stringResource(MR.strings.neiro_tracking_source_link),
        stringResource(MR.strings.neiro_tracking_source_link_about),
    ),
)

/** New series are added on those of the trackers [names] that are [ticked]. */
@Composable
private fun AddsOnRow(names: Map<Long, String>, ticked: Set<Long>, onTicked: (Set<Long>) -> Unit) {
    val title = stringResource(MR.strings.neiro_tracking_auto_on)
    RowWithDialog(title, names.filterKeys { it in ticked }.values.joinToString()) { close ->
        MultiSelectListPreferenceDialog(title, ticked, names, onTicked, close)
    }
}

@Composable
private fun ProgressRow(now: ProgressSent, onPick: (ProgressSent) -> Unit) {
    val title = stringResource(MR.strings.neiro_tracking_progress)
    RowWithDialog(title, stringResource(now.label)) { close ->
        ChoiceDialog(title, progressChoices(now), now, onPick, close)
    }
}

/** What may be sent, with what he has [now] where that isn't offered. */
@Composable
internal fun progressChoices(now: ProgressSent): List<Choice<ProgressSent>> =
    (ProgressSent.offered + now).distinct().map { Choice(it, stringResource(it.label), stringResource(it.about)) }

private val ProgressSent.label: StringResource
    get() = when (this) {
        ProgressSent.ALWAYS -> MR.strings.neiro_tracking_progress_always
        ProgressSent.ASK_WHEN_MARKED -> MR.strings.neiro_tracking_progress_ask
        ProgressSent.ONLY_READ -> MR.strings.neiro_tracking_progress_read
        ProgressSent.NEVER -> MR.strings.neiro_tracking_progress_never
        ProgressSent.ONLY_MARKED -> MR.strings.neiro_tracking_progress_marked
        ProgressSent.ONLY_ASK -> MR.strings.neiro_tracking_progress_ask_marked
    }

private val ProgressSent.about: StringResource
    get() = when (this) {
        ProgressSent.ALWAYS -> MR.strings.neiro_tracking_progress_always_about
        ProgressSent.ASK_WHEN_MARKED -> MR.strings.neiro_tracking_progress_ask_about
        ProgressSent.ONLY_READ -> MR.strings.neiro_tracking_progress_read_about
        ProgressSent.NEVER -> MR.strings.neiro_tracking_progress_never_about
        ProgressSent.ONLY_MARKED, ProgressSent.ONLY_ASK -> MR.strings.neiro_tracking_progress_marked_about
    }

@Composable
private fun RowWithDialog(title: String, value: String, dialog: @Composable (close: () -> Unit) -> Unit) {
    var isOpen by rememberSaveable { mutableStateOf(false) }
    TextPreferenceWidget(title = title, subtitle = value, onPreferenceClick = { isOpen = true })
    if (isOpen) dialog { isOpen = false }
}

/** An answer with a line under it that says what it does. */
internal class Choice<T>(val value: T, val label: String, val about: String)

/** One of [choices], [now] or none yet: a tap picks and closes. */
@Composable
private fun <T> ChoiceDialog(
    title: String,
    choices: List<Choice<T>>,
    now: T?,
    onPick: (T) -> Unit,
    onDismissRequest: () -> Unit,
) = AlertDialog(
    onDismissRequest = onDismissRequest,
    title = { Text(title) },
    text = {
        Choices(choices, now) {
            if (it != now) onPick(it)
            onDismissRequest()
        }
    },
    confirmButton = { TextButton(onClick = onDismissRequest) { Text(stringResource(MR.strings.action_cancel)) } },
)

@Composable
internal fun <T> Choices(choices: List<Choice<T>>, now: T?, onPick: (T) -> Unit) =
    Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
        choices.forEach {
            ChoiceRow(
                selected = it.value == now,
                title = it.label,
                subtitle = it.about,
                subtitleLines = 3,
                modifier = Modifier.padding(vertical = 8.dp),
                onClick = { onPick(it.value) },
            )
        }
    }

@Composable
private fun ServerRow(title: String, server: TrackerPreference) {
    val tracker = server.tracker
    val isOn by remember(tracker) { tracker.isLoggedInFlow }.collectAsState(tracker.isLoggedIn)
    SwitchPreferenceWidget(title = title, checked = isOn) { if (it) server.login() else server.logout() }
}

/** Whether MangaBaka may be asked. */
@Composable
internal fun MatchMangaBakaRow(isOn: Boolean, onChange: (Boolean) -> Unit) = SwitchPreferenceWidget(
    title = stringResource(MR.strings.neiro_match_mangabaka),
    subtitle = stringResource(MR.strings.neiro_match_mangabaka_about),
    checked = isOn,
    onCheckedChanged = onChange,
)

/** What the name in the login dialog of [tracker] begins with: one he typed. MangaUpdates has a number in its place. */
fun typedName(tracker: Tracker): String = if (tracker is MangaUpdates) "" else tracker.getUsername()

/** The user logs out of [tracker] himself. */
fun logOut(context: Context, tracker: Tracker) = context.metroGraph<AutoTrackingGraph>().logins.logOut(tracker.id)

/** Has [Logins] know where [e] says that the site of [tracker] doesn't take the login, as the user reads or changes something. */
internal fun reportLogin(context: Context, tracker: Tracker, e: Throwable) {
    if (!tracker.isLoggedIn || Refusal.of(e) != Refusal.LoggedOut) return
    val logins = context.metroGraph<AutoTrackingGraph>().logins
    logins.turnedDown(tracker.id, logins.loginOf(tracker.id))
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
                    logOut(context, tracker)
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

/** What a scan does, or what came of it, without how far it is. */
@Composable
internal fun scanWords(state: ScanState): String = when (state) {
    ScanState.None -> ""

    is ScanState.Running -> when (val wait = state.waitsFor) {
        null -> stringResource(MR.strings.neiro_scan_running)
        ScanState.Wait.Connection -> stringResource(MR.strings.neiro_scan_waits_connection)
        is ScanState.Wait.Site -> stringResource(MR.strings.neiro_scan_waits, wait.name)
    }

    is ScanState.Over -> listOfNotNull(
        state.tracked.takeIf { it > 0 }?.let { stringResource(MR.strings.neiro_scan_tracked, it) },
        state.ready.takeIf { it > 0 }?.let { stringResource(MR.strings.neiro_scan_ready, it) },
        state.toCheck.takeIf { it > 0 }?.let { stringResource(MR.strings.neiro_scan_to_check, it) },
    ).ifEmpty { listOf(stringResource(MR.strings.neiro_scan_nothing)) }.dotted()
}

private val LOGO = 40.dp

/** In this order, and then whatever else there is. */
private val FIRST = listOf(
    // AniList, MyAnimeList, Kitsu, MangaUpdates, MangaBaka
    2L, 1L, 3L, 7L, 11L,
    // Anime-Planet, Shikimori, Bangumi, Hikka, Comick
    1001L, 4L, 5L, 10L, 12L,
)
