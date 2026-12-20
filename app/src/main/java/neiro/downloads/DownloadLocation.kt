package neiro.downloads

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import androidx.core.content.ContextCompat
import com.hippo.unifile.UniFile
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import mihon.core.metro.metroGraph
import tachiyomi.domain.storage.service.StorageManager
import tachiyomi.domain.storage.service.StoragePreferences
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

@ContributesTo(AppScope::class)
interface DownloadLocationGraph {
    val storagePreferences: StoragePreferences
}

/**
 * Whether the storage location is one the app may write to. A folder picked in the system picker is one; a file path,
 * which is what an unset location is (Mihon's default folder), only with all-files access (the storage permission
 * before Android 11). Without it the folder may exist and even take new folders, but not their files.
 */
object DownloadLocation {

    private val appGraph: DownloadLocationGraph by lazy {
        Injekt.get<Application>().metroGraph<DownloadLocationGraph>()
    }

    /** Replaced by tests. */
    internal var graph: () -> DownloadLocationGraph = { appGraph }

    /** Whether the storage location is a folder the app was granted; replaced by tests. */
    internal var granted: () -> Boolean = {
        granted(graph().storagePreferences.baseStorageDirectory.get(), ::allFilesAccess)
    }

    /** Whether [location] (the storage location preference) is a folder the app may write to. */
    internal fun granted(location: String, allFiles: () -> Boolean): Boolean =
        !location.startsWith("file:", ignoreCase = true) || allFiles()

    private fun allFilesAccess(): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Environment.isExternalStorageManager()
    } else {
        ContextCompat.checkSelfPermission(
            Injekt.get<Application>(),
            Manifest.permission.WRITE_EXTERNAL_STORAGE,
        ) == PackageManager.PERMISSION_GRANTED
    }

    /** The downloads folder; null without a storage location the app may write to. */
    fun root(storageManager: StorageManager): UniFile? =
        if (granted()) storageManager.getDownloadsDirectory() else null
}
