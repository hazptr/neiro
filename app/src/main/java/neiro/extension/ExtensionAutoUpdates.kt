package neiro.extension

import android.app.Application
import android.content.pm.PackageManager
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.base.BasePreferences
import eu.kanade.presentation.more.settings.Preference
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.extension.model.InstallStep
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import logcat.LogPriority
import mihon.core.metro.metroGraph
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.concurrent.ConcurrentHashMap

@Inject
@SingleIn(AppScope::class)
class AutoUpdatePreferences(preferenceStore: PreferenceStore) {
    /** Install store updates of extensions without asking, where Android allows it. */
    val enabled = preferenceStore.getBoolean("pref_neiro_auto_update_extensions", true)
}

@ContributesTo(AppScope::class)
interface AutoUpdateGraph {
    val autoUpdatePreferences: AutoUpdatePreferences
    val basePreferences: BasePreferences
}

/**
 * Updates loaded extensions after each store refresh, but only where Android won't ask: a private copy, the private
 * or Shizuku installer, or Android's package installer (Android 12+) for a package this app installed while it may
 * install apps. Every other update keeps its Update button and Mihon's notification. Each version is tried once per run.
 */
object ExtensionAutoUpdates {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val running = MutableStateFlow<Set<String>>(emptySet())

    /** Packages being updated without the user. */
    val runningPackages: StateFlow<Set<String>> = running.asStateFlow()

    // pkgName:versionCode of the updates tried in this run
    private val attempted = ConcurrentHashMap.newKeySet<String>()

    /** Packages whose last update without the user came to nothing. */
    private val failed = MutableStateFlow<Set<String>>(emptySet())

    private val updatedNames = MutableStateFlow<List<String>>(emptyList())

    /** Names of the extensions updated since Browse last showed them. */
    val updated: StateFlow<List<String>> = updatedNames.asStateFlow()

    fun clearUpdated() = updatedNames.update { emptyList() }

    private val graph by lazy { Injekt.get<Application>().metroGraph<AutoUpdateGraph>() }

    /** The packages of [loaded] with an update that needs nothing from the user, anew when what decides it changes. */
    fun updatingThemselves(loaded: Flow<List<Extension.Loaded>>): Flow<Set<String>> = combine(
        loaded,
        failed,
        graph.autoUpdatePreferences.enabled.changes(),
        graph.basePreferences.extensionInstaller.changes(),
    ) { extensions, failed, _, _ ->
        extensions.filter { it.pkgName !in failed && updatesItself(it) }.mapTo(HashSet()) { it.pkgName }
    }

    /** Whether [extension]'s update installs on its own, so it needs no update notification. */
    fun updatesItself(extension: Extension.Installed): Boolean {
        if (extension !is Extension.Loaded || !extension.hasUpdate) return false
        if (!graph.autoUpdatePreferences.enabled.get()) return false
        if (!extension.isShared) return true
        return installsUnasked(
            installer = graph.basePreferences.extensionInstaller.get(),
            // Android's question comes up over whatever the user is doing when the permission was taken away
            isAllowed = { Injekt.get<Application>().packageManager.canRequestPackageInstalls() },
            isOwn = {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && installedByThisApp(extension.pkgName)
            },
        )
    }

    /**
     * Whether [installer] updates a shared extension without a question: Android's own only while the app may install
     * apps ([isAllowed]), and only one the app may replace silently ([isOwn]).
     */
    internal fun installsUnasked(
        installer: BasePreferences.ExtensionInstaller,
        isAllowed: () -> Boolean,
        isOwn: () -> Boolean,
    ): Boolean = when (installer) {
        BasePreferences.ExtensionInstaller.PRIVATE, BasePreferences.ExtensionInstaller.SHIZUKU -> true
        BasePreferences.ExtensionInstaller.PACKAGEINSTALLER -> isAllowed() && isOwn()
        BasePreferences.ExtensionInstaller.LEGACY -> false
    }

    /** Starts the updates of [loaded] that [updatesItself], skipping any the installer already has. */
    fun start(manager: ExtensionManager, loaded: Collection<Extension.Loaded>) {
        val available = manager.availableExtensionsFlow.value
        loaded
            .filter { updatesItself(it) && !manager.isInstalling(it.pkgName) }
            .forEach { extension ->
                val version = available.filter { it.pkgName == extension.pkgName }.maxOfOrNull { it.versionCode }
                if (!attempted.add("${extension.pkgName}:$version")) return@forEach
                if (extension.pkgName in running.getAndUpdate { it + extension.pkgName }) return@forEach
                failed.update { it - extension.pkgName }
                scope.launch {
                    val result = try {
                        manager.updateExtension(extension).first { it.isCompleted() }
                    } catch (e: Exception) {
                        logcat(LogPriority.WARN, e) { "Automatic update of ${extension.pkgName} failed" }
                        InstallStep.Error
                    }
                    if (result != InstallStep.Installed) failed.update { it + extension.pkgName }
                    running.update { it - extension.pkgName }
                    if (result == InstallStep.Installed) updatedNames.update { it + extension.name }
                }
            }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun installedByThisApp(pkgName: String): Boolean {
        val context = Injekt.get<Application>()
        return try {
            context.packageManager.getInstallSourceInfo(pkgName).installingPackageName == context.packageName
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }
}

/** The switch on the Neiro settings screen. */
@Composable
fun autoUpdatePreference(): Preference.PreferenceItem.SwitchPreference {
    val context = LocalContext.current
    val preferences = remember { context.metroGraph<AutoUpdateGraph>().autoUpdatePreferences }
    return Preference.PreferenceItem.SwitchPreference(
        preference = preferences.enabled,
        title = stringResource(MR.strings.neiro_browse_auto_update),
    )
}
