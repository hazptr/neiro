package neiro.app

import android.content.Context
import android.content.pm.PackageInstaller
import android.os.Build

/**
 * Whether an app store installed Neiro, F-Droid for one. It brings the updates then, so Neiro doesn't look for its own.
 */
fun Context.isFromStore(): Boolean {
    val installer: String?
    var isStore = false
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val source = packageManager.getInstallSourceInfo(packageName)
        installer = source.installingPackageName
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            isStore = source.packageSource == PackageInstaller.PACKAGE_SOURCE_STORE
        }
    } else {
        @Suppress("DEPRECATION")
        installer = packageManager.getInstallerPackageName(packageName)
    }
    // Its own update makes Neiro the installer, whatever the source says
    return installer != packageName && (isStore || installer in STORES)
}

/** For Android before 13, and stores that don't say they are one. */
private val STORES = setOf(
    "org.fdroid.fdroid",
    "org.fdroid.basic",
    "org.fdroid.fdroid.privileged",
    "com.looker.droidify",
    "com.machiav3.fdroid",
    "dev.imranr.obtainium",
    "dev.imranr.obtainium.fdroid",
)
