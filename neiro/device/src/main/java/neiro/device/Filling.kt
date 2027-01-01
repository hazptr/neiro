package neiro.device

import android.content.Intent
import androidx.core.content.FileProvider

/**
 * From the first start to a library: `library.tachibk`, which has four series, and the test source allowed to run. Only
 * with words that the last released versions have too. An [outdated] app is a published one that isn't the last.
 */
internal fun Check.fill(outdated: Boolean = false) {
    val backup = context.filesDir.resolve("library.tachibk")
    val _ = context.assets.open(backup.name).use { from -> backup.outputStream().use { from.copyTo(it) } }
    // From this process, as only it may let the app read the file
    context.startActivity(
        Intent(Intent.ACTION_SEND).setPackage(app).setType("application/x-protobuf+gzip")
            .putExtra(Intent.EXTRA_STREAM, FileProvider.getUriForFile(context, "neiro.device.files", backup))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
    )
    tap("Restore")
    see("4 series")
    tap("Start")
    // Its page slides away over the tabs
    seeNo("4 series")
    if (outdated) {
        // It asks GitHub once setup is over, and lays a page over the app when that answers
        see("New version available!")
        tap("Not now")
        seeNo("New version available!")
    }

    tap("Browse")
    tap("\\d+ disabled")
    tap("A bookshelf")
    tap("Trust")
    see("Untrusted extension")
    tap("Trust")
    see("4 in library")
    start()
}
