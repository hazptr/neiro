package neiro.setup

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import dev.icerock.moko.resources.StringResource
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.backup.BackupDecoder
import eu.kanade.tachiyomi.data.backup.restore.BackupRestoreWorker
import eu.kanade.tachiyomi.data.backup.restore.RestoreOptions
import eu.kanade.tachiyomi.util.system.DeviceUtil
import eu.kanade.tachiyomi.util.system.launchOrToast
import eu.kanade.tachiyomi.util.system.workManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import logcat.LogPriority
import mihon.core.metro.metroGraph
import mihon.core.navigation.LocalNavigator
import mihon.core.navigation.RestoreBackupRoute
import neiro.backup.BackupErrors
import neiro.discover.DiscoverGraph
import neiro.downloads.DownloadLocation
import neiro.home.HomePreferences
import neiro.look.LookDraft
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.MR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.time.Duration.Companion.seconds

/** What is wrong with a file picked as a backup, and the [reason] in full. */
data class FileProblem(val kind: Kind, val reason: String) {

    enum class Kind(val title: StringResource) {
        UNREADABLE(MR.strings.neiro_restore_unreadable),
        NOT_A_BACKUP(MR.strings.neiro_restore_not_a_backup),
        DAMAGED(MR.strings.neiro_restore_damaged),
        JSON(MR.strings.neiro_restore_json),
    }

    companion object {
        /** What a file that starts with [head] is when it can't be read as a backup. */
        internal fun kindOf(head: ByteArray): Kind = when {
            head.size >= 2 && head[0] == 0x1f.toByte() && head[1] == 0x8b.toByte() -> Kind.DAMAGED
            head.firstOrNull() == '{'.code.toByte() -> Kind.JSON
            else -> Kind.NOT_A_BACKUP
        }
    }
}

/** Mihon's restore of a backup, wherever it was started: how far it is and what it left to do. */
@Inject
@SingleIn(AppScope::class)
class Restore(
    private val context: Context,
    private val decoder: BackupDecoder,
    preferenceStore: PreferenceStore,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val atWork: Flow<Boolean> =
        context.workManager.getWorkInfosByTagFlow(BackupRestoreWorker::class.java.name)
            .map { infos -> infos.any { !it.state.isFinished } }

    /** From the file picked until its restore is under way: a large one takes a while to look through. */
    private val checking = MutableStateFlow(false)

    private var job: Job? = null

    /** One waits or runs, also right after the app was killed: Android starts it again. */
    val running: Flow<Boolean> =
        combine(atWork, checking) { atWork, checking -> atWork || checking }.distinctUntilChanged()

    private val _share = MutableStateFlow(0f)

    /** How much of it is done, 0 to 1. */
    val share: StateFlow<Float> = _share.asStateFlow()

    private val _problem = MutableStateFlow<FileProblem?>(null)

    /** Why the file picked last isn't being restored. */
    val problem: StateFlow<FileProblem?> = _problem.asStateFlow()

    /** The last one was cancelled or failed. */
    val stopped = preferenceStore.getBoolean(Preference.appStateKey("neiro_restore_stopped"), false)

    /** How many entries of its error log nobody looked at. */
    val failed = preferenceStore.getInt(Preference.appStateKey("neiro_restore_failed"), 0)

    val log = preferenceStore.getString(Preference.appStateKey("neiro_restore_log"), "")

    /** The backup picked last. */
    private val file = preferenceStore.getString(Preference.appStateKey("neiro_restore_file"), "")

    /** Restores all of the backup [uri], or says what is wrong with it. */
    fun start(uri: Uri) {
        job?.cancel()
        _share.value = 0f
        _problem.value = null
        // The backup's colours win
        LookDraft.drop()
        checking.value = true
        job = scope.launch {
            try {
                val problem = problemWith(uri)
                ensureActive()
                _problem.value = problem
                if (problem != null) return@launch
                file.set(uri.toString())
                stopped.set(false)
                BackupRestoreWorker.start(context.workManager, uri, RestoreOptions())
                // One that is over before it was seen
                val _ = withTimeoutOrNull(2.seconds) { atWork.first { it } }
            } finally {
                // Another file may have been picked meanwhile
                if (isActive) checking.value = false
            }
        }
    }

    /** Restores the backup picked last again. False without one. */
    fun again(): Boolean {
        val last = file.get().ifEmpty { return false }
        start(last.toUri())
        return true
    }

    fun cancel() {
        job?.cancel()
        checking.value = false
        scope.launch {
            // One that hasn't begun yet stops without a word
            if (atWork.first()) stopped.set(true)
            BackupRestoreWorker.stop(context.workManager)
        }
    }

    fun problemSeen() {
        _problem.value = null
    }

    /** Where the folder picker opens: at the folder the backup came from. */
    fun startFolder(): Uri? {
        val uri = file.get().ifEmpty { return null }.toUri()
        if (uri.authority != EXTERNAL_STORAGE || !DocumentsContract.isDocumentUri(context, uri)) return null
        val folder = folderOf(DocumentsContract.getDocumentId(uri)) ?: return null
        return DocumentsContract.buildDocumentUri(uri.authority, folder)
    }

    private fun problemWith(uri: Uri): FileProblem? {
        val head = try {
            context.contentResolver.openInputStream(uri)!!.use { input ->
                ByteArray(2).let { it.copyOf(input.read(it).coerceAtLeast(0)) }
            }
        } catch (e: Exception) {
            return FileProblem(FileProblem.Kind.UNREADABLE, BackupErrors.reported(e, uri))
        }
        return try {
            val (entries, backup) = decoder.decodeMetadata(uri)
            val isEmpty = entries == 0 && backup.backupPreferences.isEmpty() && backup.backupCategories.isEmpty()
            if (isEmpty) FileProblem(FileProblem.Kind.NOT_A_BACKUP, "") else null
        } catch (e: Exception) {
            FileProblem(FileProblem.kindOf(head), BackupErrors.reported(e, uri))
        }
    }

    /** From Mihon's `BackupNotifier`: [done] of [total] are restored. */
    fun onProgress(done: Int, total: Int) {
        _share.value = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
    }

    /** From Mihon's `BackupNotifier`: it was cancelled or failed. */
    fun onStopped() = stopped.set(true)

    /** From Mihon's `BackupNotifier`: it ended, with [errors] written to [path]. */
    fun onEnd(errors: Int, path: String) {
        stopped.set(false)
        failed.set(errors)
        log.set(path)
        DownloadLocation.onRestored()
        // An older Neiro's tabs
        HomePreferences.instance.carryOldTabs()
        context.metroGraph<DiscoverGraph>().discoverFill.onRestored()
    }

    companion object {
        private const val EXTERNAL_STORAGE = "com.android.externalstorage.documents"

        val instance: Restore by lazy { Injekt.get<Application>().metroGraph<SetupGraph>().restore }

        /** The folder of the document [id], or the one its automatic backups' folder is in: Mihon's own. */
        internal fun folderOf(id: String): String? {
            val folder = id.substringBeforeLast('/', "").ifEmpty { return null }
            return folder.removeSuffix("/autobackup")
        }
    }
}

/** Picks a backup and restores it. */
@Composable
fun rememberRestorePicker(): () -> Unit {
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        try {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: SecurityException) {
            context.logcat(LogPriority.WARN, e)
        }
        if (DeviceUtil.isMiui && DeviceUtil.isMiuiOptimizationDisabled()) {
            // Mihon's screen warns of what that breaks
            navigator.push(RestoreBackupRoute(uri.toString()))
        } else {
            Restore.instance.start(uri)
        }
    }
    return { launcher.launchOrToast(context, arrayOf("*/*")) }
}
