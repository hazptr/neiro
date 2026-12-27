package neiro.storage

import android.content.Context
import androidx.core.net.toUri
import com.hippo.unifile.UniFile
import tachiyomi.domain.storage.service.StoragePreferences

/** The way of the downloads from the app's own storage, where they are while no folder is picked, to the first one picked. */
enum class DownloadsMove {
    NONE,

    /** Being copied: the app still uses its own. */
    COPYING,

    /** All copied and the folder in use: what is left in the app's own storage goes. */
    CLEARING,

    /** Called off: the copies go, then the folder is forgotten. */
    BACK,
}

/** Whether the user picked a folder. The default of the storage location is the app's own storage. */
val StoragePreferences.hasFolder: Boolean
    get() = baseStorageDirectory.isSet()

/** Whether downloads are in the app's own storage though a folder is picked. */
val StoragePreferences.isMoving: Boolean
    get() = downloadsMove.get().let { it == DownloadsMove.COPYING || it == DownloadsMove.BACK }

/** The downloads folder in the app's own storage. */
fun StoragePreferences.ownDownloads(context: Context): UniFile? =
    UniFile.fromUri(context, baseStorageDirectory.defaultValue().toUri())?.createDirectory("downloads")
