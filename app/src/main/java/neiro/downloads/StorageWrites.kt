package neiro.downloads

import android.content.Context
import com.hippo.unifile.UniFile
import dev.icerock.moko.resources.StringResource
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.storage.displayablePath
import tachiyomi.i18n.MR
import java.io.IOException

/**
 * The downloader's new files and folders: an error naming the one the storage refused, where a null check would throw
 * one that says nothing (a folder the app may see but not write to, as Mihon's default folder without all-files access).
 */
object StorageWrites {

    /** The folder [name] made in [dir]. */
    fun directory(context: Context, dir: UniFile, name: String): UniFile =
        directory(dir, name) { res, path -> context.stringResource(res, path) }

    /** The file [name] made in [dir]. */
    fun file(context: Context, dir: UniFile, name: String): UniFile =
        file(dir, name) { res, path -> context.stringResource(res, path) }

    internal fun directory(dir: UniFile, name: String, text: (StringResource, String) -> String): UniFile =
        dir.createDirectory(name) ?: throw failed(dir, name, MR.strings.storage_failed_to_create_directory, text)

    internal fun file(dir: UniFile, name: String, text: (StringResource, String) -> String): UniFile =
        dir.createFile(name) ?: throw failed(dir, name, MR.strings.neiro_storage_failed_to_create_file, text)

    private fun failed(dir: UniFile, name: String, res: StringResource, text: (StringResource, String) -> String) =
        IOException(text(res, "${dir.displayablePath}/$name"))
}
