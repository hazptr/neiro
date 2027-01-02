package neiro.setup

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavKey
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.relativeDateText
import eu.kanade.presentation.util.rememberIs24HourSystem
import eu.kanade.tachiyomi.data.backup.restore.RestoreOptions
import eu.kanade.tachiyomi.util.system.DeviceUtil
import eu.kanade.tachiyomi.util.system.launchOrToast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.toKotlinLocalDate
import kotlinx.serialization.Serializable
import mihon.app.di.appGraph
import mihon.core.metro.metroGraph
import mihon.core.navigation.LocalNavigator
import mihon.core.navigation.Navigator
import mihon.core.navigation.RestoreBackupRoute
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Folder
import neiro.look.RadioButton
import neiro.look.appLook
import neiro.look.lookColors
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.pluralStringResource
import tachiyomi.presentation.core.i18n.stringResource
import java.time.LocalDateTime

/** Where a backup comes from; [withOptions]: what of it is restored is asked next. */
@Serializable
data class RestoreFromRoute(val withOptions: Boolean) : NavKey

/** Opens [RestoreFromScreen] if an app like this one is installed. Else there is only a file to pick. */
suspend fun opensRestoreFrom(context: Context, navigator: Navigator, withOptions: Boolean = true): Boolean {
    if (findLikeApps(context, withIcons = false).isEmpty()) return false
    navigator.push(RestoreFromRoute(withOptions))
    return true
}

/** Restores a backup, of an app like this one if there is any, else from a file. */
@Composable
fun rememberRestorePicker(): () -> Unit {
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val restore = rememberRestoring(withOptions = false)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) restore(uri, false)
    }
    return {
        scope.launch {
            if (!opensRestoreFrom(context, navigator, withOptions = false)) {
                launcher.launchOrToast(context, arrayOf("*/*"))
            }
        }
    }
}

/** Restores the backup it is given, which can surely be read if that [isRead] already. */
@Composable
private fun rememberRestoring(withOptions: Boolean): (uri: Uri, isRead: Boolean) -> Unit {
    val navigator = LocalNavigator.current
    return { uri, isRead ->
        when {
            // Mihon's screen also warns of what that breaks
            withOptions || (DeviceUtil.isMiui && DeviceUtil.isMiuiOptimizationDisabled()) ->
                navigator.push(RestoreBackupRoute(uri.toString()))

            isRead -> Restore.instance.start(uri, RestoreOptions())

            else -> Restore.instance.check(uri)
        }
    }
}

/** The [backups] in the folder of [app], of all the [apps] there are; [count] is how many series the [picked] one has. */
internal data class RestoreFromState(
    val apps: List<LikeApp>,
    val app: String? = null,
    val backups: List<FoundBackup> = emptyList(),
    val picked: FoundBackup? = null,
    val count: Int? = null,
)

internal class RestoreFromModel(private val restore: Restore, private val folder: OtherFolder) : ViewModel() {

    private val _state = MutableStateFlow(RestoreFromState(emptyList()))
    val state: StateFlow<RestoreFromState> = _state.asStateFlow()

    private var reading: Job? = null
    private var counting: Job? = null

    /** Also after the other app was open: a backup made there is picked. */
    fun read() {
        reading?.cancel()
        reading = viewModelScope.launch(Dispatchers.IO) {
            val app = folder.app
            val backups = folder.backups()
            ensureActive()
            val before = _state.value
            _state.update { it.copy(app = app, backups = backups) }
            val isSame = before.app == app && before.backups.firstOrNull() == backups.firstOrNull()
            if (!isSame || before.picked !in backups) pick(backups.firstOrNull())
        }
    }

    fun choose(uri: Uri, app: String) {
        folder.choose(uri, app)
        read()
    }

    fun pick(backup: FoundBackup?) {
        counting?.cancel()
        _state.update { it.copy(picked = backup, count = null) }
        if (backup == null) return
        counting = viewModelScope.launch(Dispatchers.IO) {
            val count = restore.count(folder.uriOf(backup))
            ensureActive()
            _state.update { it.copy(count = count) }
        }
    }

    fun uriOf(backup: FoundBackup): Uri = folder.uriOf(backup)

    /** Left without a restore. */
    override fun onCleared() {
        if (!restore.isOpen) folder.letGo()
    }
}

internal class RestoreFromActions(
    val onBack: () -> Unit,
    val onChoose: (LikeApp) -> Unit,
    val onPick: (FoundBackup) -> Unit,
    val onOpen: (LikeApp) -> Unit,
    val onFile: () -> Unit,
    val onRestore: () -> Unit,
)

@Composable
internal fun RestoreFromScreen(withOptions: Boolean) {
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    val model = viewModel { context.metroGraph<SetupGraph>().run { RestoreFromModel(restore, otherFolder) } }
    val state by model.state.collectAsStateWithLifecycle()
    val apps = rememberLikeApps()
    val restore = remember { Restore.instance }
    val isChecking by restore.checking.collectAsStateWithLifecycle()
    val problem by restore.problem.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        model.read()
        onPauseOrDispose {}
    }
    val start = rememberRestoring(withOptions)
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) start(uri, false)
    }
    var choosing by rememberSaveable { mutableStateOf<String?>(null) }
    val folders = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        val app = choosing
        if (uri != null && app != null) model.choose(uri, app)
    }
    problem?.let { FileProblemDialog(it, restore::problemSeen) }
    RestoreFromContent(
        state = state.copy(apps = apps),
        isChecking = isChecking,
        actions = RestoreFromActions(
            onBack = navigator::pop,
            onChoose = {
                choosing = it.id
                folders.launchOrToast(context, folderOf(it.name))
            },
            onPick = model::pick,
            onOpen = { context.openLikeApp(it.id) },
            onFile = { files.launchOrToast(context, arrayOf("*/*")) },
            onRestore = { state.picked?.let { start(model.uriOf(it), state.count != null) } },
        ),
    )
}

/** The folder all of these apps make unless told otherwise. Android opens its own last place when it isn't there. */
private fun folderOf(name: String): Uri =
    DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:$name")

/** The [state]'s apps, the backups under the one whose folder was chosen, and any other file. */
@Composable
internal fun RestoreFromContent(state: RestoreFromState, isChecking: Boolean, actions: RestoreFromActions) {
    val chosen = state.apps.firstOrNull { it.id == state.app }
    val isEmpty = chosen != null && state.backups.isEmpty()
    Scaffold(
        topBar = {
            AppBar(
                title = stringResource(MR.strings.pref_restore_backup),
                navigateUp = actions.onBack,
                scrollBehavior = it,
            )
        },
        bottomBar = {
            if (chosen == null) return@Scaffold
            Centred(Modifier.navigationBarsPadding()) {
                if (isEmpty) {
                    StartButton(stringResource(MR.strings.neiro_restore_open_app, chosen.name)) {
                        actions.onOpen(chosen)
                    }
                } else {
                    StartButton(stringResource(MR.strings.action_restore), !isChecking, actions.onRestore)
                }
            }
        },
    ) { padding ->
        Centred(Modifier.verticalScroll(rememberScrollState()).padding(padding)) {
            state.apps.forEach { app ->
                AppRow(app, isChosen = app == chosen) { actions.onChoose(app) }
                if (app != chosen) return@forEach
                if (isEmpty) {
                    NoBackup()
                } else {
                    Backups(state, actions.onPick)
                    ActionLine(
                        text = stringResource(MR.strings.neiro_restore_new),
                        action = stringResource(MR.strings.neiro_restore_open_app, app.name),
                        onClick = { actions.onOpen(app) },
                    )
                }
            }
            ActionLine(
                text = stringResource(MR.strings.neiro_restore_another),
                action = stringResource(MR.strings.neiro_setup_choose),
                onClick = actions.onFile,
                leading = {
                    Box(Modifier.size(40.dp), Alignment.Center) {
                        Icon(MaterialSymbols.Rounded.Folder, contentDescription = null, tint = lookColors.mid)
                    }
                },
            )
        }
    }
}

/** One column, in the middle of a wide window. */
@Composable
internal fun Centred(modifier: Modifier, content: @Composable () -> Unit) {
    Box(modifier.fillMaxWidth(), Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 560.dp).fillMaxWidth()) { content() }
    }
}

@Composable
internal fun AppIcon(icon: ImageBitmap, size: Dp) =
    Image(icon, contentDescription = null, Modifier.size(size).clip(appLook.iconShape))

@Composable
private fun AppRow(app: LikeApp, isChosen: Boolean, onChoose: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onChoose)
            .heightIn(min = 72.dp)
            .padding(horizontal = appLook.margin),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        app.icon?.let { AppIcon(it, 40.dp) }
        Text(
            text = app.name,
            modifier = Modifier.weight(1f),
            color = lookColors.ink,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val action = if (isChosen) MR.strings.neiro_restore_change else MR.strings.neiro_restore_choose_folder
        Answer(stringResource(action), lookColors.accent)
    }
}

@Composable
private fun Backups(state: RestoreFromState, onPick: (FoundBackup) -> Unit) {
    // Several apps may use one folder
    val isMixed = state.backups.distinctBy { it.app }.size > 1
    Column(Modifier.selectableGroup()) {
        state.backups.forEach { backup ->
            val isPicked = backup == state.picked
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectable(isPicked, role = Role.RadioButton) { onPick(backup) }
                    .heightIn(min = 56.dp)
                    .padding(horizontal = appLook.margin, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(40.dp), Alignment.Center) { RadioButton(isPicked, onClick = null) }
                Column(Modifier.weight(1f, fill = false)) {
                    Text(
                        text = madeText(backup.made),
                        color = lookColors.ink,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    if (isPicked && state.count != null) {
                        Text(
                            text = pluralStringResource(MR.plurals.neiro_restore_series, state.count, state.count),
                            color = lookColors.mid,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                if (isMixed) state.apps.firstOrNull { it.id == backup.app }?.icon?.let { AppIcon(it, 20.dp) }
            }
        }
    }
}

/** When a backup was made: "Yesterday, 10:24 PM". */
@Composable
internal fun madeText(made: LocalDateTime): String =
    "${relativeDateText(made.toLocalDate().toKotlinLocalDate())}, ${timeOf(made)}"

@Composable
private fun timeOf(made: LocalDateTime): String {
    val context = LocalContext.current
    val locale = LocalLocale.current.platformLocale
    val is24Hours = rememberIs24HourSystem()
    val format = remember(locale, is24Hours) {
        UiPreferences.timeFormat(context.appGraph.uiPreferences.timeFormat.get(), locale, is24Hours)
    }
    return format.format(made)
}

/** Where one is made, in the other app's own words. */
@Composable
private fun NoBackup() {
    Column(
        Modifier.padding(start = appLook.margin, end = appLook.margin, top = 16.dp, bottom = 20.dp),
        Arrangement.spacedBy(4.dp),
    ) {
        Text(
            stringResource(MR.strings.neiro_restore_none),
            color = lookColors.ink,
            style = MaterialTheme.typography.titleMedium,
        )
        Text(
            listOf(MR.strings.label_settings, MR.strings.label_data_storage, MR.strings.pref_create_backup)
                .map { stringResource(it) }.joinToString(" › "),
            color = lookColors.mid,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}
