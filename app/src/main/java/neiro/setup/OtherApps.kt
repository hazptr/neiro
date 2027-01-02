package neiro.setup

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.DocumentsContract
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.hippo.unifile.UniFile
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.util.system.dpToPx
import eu.kanade.tachiyomi.util.system.startActivityOrToast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import logcat.LogPriority
import neiro.downloads.FolderRequest
import neiro.storage.hasFolder
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.storage.service.StoragePreferences
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/** An app like this one, whose backups can be restored here. */
internal data class LikeApp(val id: String, val name: String, val icon: ImageBitmap?)

/** What their ids are or start with. */
private val FAMILIES = listOf("app.mihon", "app.komikku", "eu.kanade.tachiyomi", "app.neiro")

/** Which of the [installed] apps are like this one, whose id is [own]. Extensions share the start of theirs. */
internal fun likeApps(installed: List<String>, own: String): List<String> {
    fun family(id: String) = FAMILIES.indexOfFirst { id == it || id.startsWith("$it.") }
    return installed
        .filter { it != own && family(it) >= 0 && !it.startsWith("eu.kanade.tachiyomi.extension") }
        .sortedWith(compareBy(::family).thenBy { it })
}

internal suspend fun findLikeApps(context: Context, withIcons: Boolean): List<LikeApp> = withContext(Dispatchers.IO) {
    val packages = context.packageManager
    val installed = packages.getInstalledApplications(0).filter { it.enabled }.associateBy { it.packageName }
    likeApps(installed.keys.toList(), context.packageName)
        .filter { packages.getLaunchIntentForPackage(it) != null }
        .map { id ->
            val app = installed.getValue(id)
            val size = 40.dpToPx
            LikeApp(
                id = id,
                name = app.loadLabel(packages).toString(),
                icon = if (withIcons) app.loadIcon(packages).toBitmap(size, size).asImageBitmap() else null,
            )
        }
}

/** Looked for again each time the app comes to the front. */
@Composable
internal fun rememberLikeApps(): List<LikeApp> {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var apps by remember { mutableStateOf(emptyList<LikeApp>()) }
    LifecycleResumeEffect(Unit) {
        val job = scope.launch { apps = findLikeApps(context, withIcons = true) }
        onPauseOrDispose { job.cancel() }
    }
    return apps
}

/** Opens [app] at its settings, or as its launcher icon does where it doesn't answer that. */
internal fun Context.openLikeApp(app: String) {
    val settings = Intent(Intent.ACTION_APPLICATION_PREFERENCES).setPackage(app).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    val answers = packageManager.queryIntentActivities(settings, PackageManager.MATCH_DEFAULT_ONLY).isNotEmpty()
    startActivityOrToast(settings.takeIf { answers } ?: packageManager.getLaunchIntentForPackage(app) ?: settings)
}

/** What stands in a folder: [modified] in milliseconds. */
internal data class FolderFile(val id: String, val name: String, val modified: Long, val isFolder: Boolean)

/** A backup in a folder, [made] by [app] if its name says so. */
internal data class FoundBackup(val id: String, val made: LocalDateTime, val app: String?)

private const val MOST_BACKUPS = 10

private val MADE = Regex("""(\d{4})-(\d{2})-(\d{2})_(\d{2})-(\d{2})(?:-(\d{2}))?""")

/** The newest backups in the folder [root] of an app like this one, or in one of its backup folders. */
internal fun findBackups(
    root: String,
    zone: ZoneId = ZoneId.systemDefault(),
    children: (String) -> List<FolderFile>,
): List<FoundBackup> {
    val top = children(root)
    val byHand = top.inside("backup", children)
    val all = top + byHand + top.inside("autobackup", children) + top.inside("automatic", children) +
        byHand.inside("automatic", children)
    return all
        .filter { !it.isFolder && (it.name.endsWith(".tachibk") || it.name.endsWith(".proto.gz")) }
        .map { file ->
            FoundBackup(
                id = file.id,
                made = madeAt(file.name) ?: LocalDateTime.ofInstant(Instant.ofEpochMilli(file.modified), zone),
                app = MADE.find(file.name)?.let { file.name.take(it.range.first).removeSuffix("_") }
                    ?.takeIf { '.' in it },
            )
        }
        .sortedByDescending { it.made }
        .take(MOST_BACKUPS)
}

private fun List<FolderFile>.inside(name: String, children: (String) -> List<FolderFile>): List<FolderFile> =
    filter { it.isFolder && it.name.equals(name, ignoreCase = true) }.flatMap { children(it.id) }

/** When the backup called [name] was made. */
internal fun madeAt(name: String): LocalDateTime? {
    val parts = MADE.find(name)?.groupValues?.drop(1)?.map { it.toIntOrNull() ?: 0 } ?: return null
    return try {
        LocalDateTime.of(parts[0], parts[1], parts[2], parts[3], parts[4], parts[5])
    } catch (_: DateTimeException) {
        null
    }
}

/** The folder of another app the user lets this one look for backups in. It is only read, and let go after the restore. */
@Inject
@SingleIn(AppScope::class)
class OtherFolder(
    private val context: Context,
    private val storagePreferences: StoragePreferences,
    private val folderRequest: FolderRequest,
    preferenceStore: PreferenceStore,
) {
    private val folder = preferenceStore.getString(Preference.appStateKey("neiro_restore_folder"), "")

    private val owner = preferenceStore.getString(Preference.appStateKey("neiro_restore_folder_app"), "")

    /** The app whose folder was chosen, also after this one was killed while the other was open. */
    val app: String? get() = owner.get().ifEmpty { null }

    private val uri: Uri? get() = folder.get().ifEmpty { null }?.let(Uri::parse)

    fun choose(uri: Uri, app: String) {
        if (this.uri != uri) letGo()
        try {
            context.contentResolver.takePersistableUriPermission(uri, FLAGS)
        } catch (e: SecurityException) {
            // Readable for now, which is enough: the backup is copied then
            logcat(LogPriority.WARN, e)
        }
        folder.set(uri.toString())
        owner.set(app)
    }

    fun letGo() {
        val uri = uri ?: return
        folder.delete()
        owner.delete()
        if (Uri.parse(storagePreferences.baseStorageDirectory.get()).isTreeOf(uri)) return
        if (context.contentResolver.persistedUriPermissions.none { it.uri == uri }) return
        context.contentResolver.releasePersistableUriPermission(uri, FLAGS)
    }

    internal fun backups(): List<FoundBackup> {
        val uri = uri ?: return emptyList()
        return findBackups(DocumentsContract.getTreeDocumentId(uri)) { children(uri, it) }
    }

    internal fun uriOf(backup: FoundBackup): Uri = DocumentsContract.buildDocumentUriUsingTree(uri, backup.id)

    /** The name of the app whose downloads could be used here too: they are in the folder, and none was picked yet. */
    internal fun offered(): String? {
        val uri = uri ?: return null
        if (storagePreferences.hasFolder) return null
        val hasDownloads = children(uri, DocumentsContract.getTreeDocumentId(uri))
            .inside("downloads") { children(uri, it) }.isNotEmpty()
        if (!hasDownloads) return null
        return try {
            context.packageManager.run { getApplicationLabel(getApplicationInfo(owner.get(), 0)).toString() }
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
    }

    /** Makes it this app's own, as if it was picked in the settings. */
    fun use() {
        val picked = uri?.let { UniFile.fromUri(context, it) } ?: return
        folderRequest.picking().set(picked.uri.toString())
    }

    private fun children(tree: Uri, id: String): List<FolderFile> = try {
        context.contentResolver.query(
            DocumentsContract.buildChildDocumentsUriUsingTree(tree, id),
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
            ),
            null,
            null,
            null,
        )?.use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val isFolder = cursor.getString(3) == DocumentsContract.Document.MIME_TYPE_DIR
                    add(FolderFile(cursor.getString(0), cursor.getString(1).orEmpty(), cursor.getLong(2), isFolder))
                }
            }
        }.orEmpty()
    } catch (e: Exception) {
        // Deleted, or its card is out
        logcat(LogPriority.WARN, e)
        emptyList()
    }

    private companion object {
        /** To write only if it becomes this app's own. */
        const val FLAGS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    }
}
