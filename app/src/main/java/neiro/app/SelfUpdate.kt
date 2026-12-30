package neiro.app

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.core.content.IntentCompat
import androidx.core.graphics.drawable.toBitmap
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.extension.util.ExtensionInstaller
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.util.storage.getUriCompat
import eu.kanade.tachiyomi.util.storage.saveTo
import eu.kanade.tachiyomi.util.system.hasMiuiPackageInstaller
import eu.kanade.tachiyomi.util.system.notify
import eu.kanade.tachiyomi.util.system.startActivityOrToast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import logcat.LogPriority
import okhttp3.OkHttpClient
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.system.logcat
import tachiyomi.i18n.MR
import java.io.File

/**
 * Neiro's own update, with the profile that lets Android compile it while it installs: without one the app runs
 * uncompiled, which is two to three times slower, until the device has been idle for long.
 */
object SelfUpdate {
    private const val RESULT = "neiro.app.SelfUpdate.RESULT"
    private const val NOTIFICATION = -9021

    /** Android's name for an app's only file, and the one it wants for its profile. */
    private const val BASE = "base"

    private fun File.profile() = File(parentFile, "$nameWithoutExtension.dm")

    private val installing = MutableStateFlow(false)

    /** From asking Android until it has a question for the user, or an error. When it is done the app is closed. */
    val isInstalling = installing.asStateFlow()

    /** The marker that the app was replaced from here. */
    private fun Context.marker() = File(noBackupFilesDir, "self-update")

    fun apk(context: Context) = File(context.externalCacheDir, "update.apk")

    /** Beside [apk], from the release that [link] is of; one without it installs as well. */
    suspend fun fetchProfile(client: OkHttpClient, link: String, apk: File) {
        val profile = apk.profile()
        profile.delete()
        try {
            client.newCall(GET(profileLink(link, Build.VERSION.SDK_INT))).awaitSuccess().body.source().saveTo(profile)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "No profile for the update" }
            profile.delete()
        }
    }

    /** Android 12 reads another format. Not named after a processor: older versions would take it for their app. */
    internal fun profileLink(apkLink: String, sdk: Int): String =
        "${apkLink.substringBeforeLast('/')}/neiro-profile-${if (sdk >= Build.VERSION_CODES.S) 31 else 29}.dm"

    /** Asks Android to install [apk]. */
    suspend fun install(context: Context, apk: File) {
        // Another one now would end it
        if (installing.value) return
        // Xiaomi's installer fails what doesn't come as a file
        if (context.hasMiuiPackageInstaller) return installFile(context, apk)
        val installer = context.packageManager.packageInstaller
        var id = -1
        try {
            withContext(Dispatchers.IO) {
                // One that was left unanswered
                installer.mySessions
                    .filter { it.appPackageName == context.packageName }
                    .forEach { installer.abandonSession(it.sessionId) }
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                params.setAppPackageName(context.packageName)
                // An app may update itself without a question. Where there is one, newer versions show these in it
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
                params.setAppLabel(context.applicationInfo.loadLabel(context.packageManager))
                params.setAppIcon(context.applicationInfo.loadIcon(context.packageManager).toBitmap())
                id = installer.createSession(params)
                installer.openSession(id).use { session ->
                    session.write("$BASE.apk", apk)
                    apk.profile().takeIf(File::exists)?.let { session.write("$BASE.dm", it) }
                    context.marker().writeText("$id")
                    installing.value = true
                    @SuppressLint("RequestInstallPackagesPolicy")
                    session.commit(context.resultOf(id))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e)
            installing.value = false
            if (id != -1) {
                val _ = runCatching { installer.abandonSession(id) }
            }
            installFile(context, apk)
        }
    }

    private fun PackageInstaller.Session.write(name: String, file: File) {
        openWrite(name, 0, file.length()).use { out ->
            file.inputStream().use { it.copyTo(out) }
            fsync(out)
        }
    }

    private fun Context.resultOf(session: Int) = PendingIntent.getBroadcast(
        this,
        session,
        Intent(this, SelfUpdateReceiver::class.java).setAction(RESULT),
        // Android writes the result into it
        PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0,
    ).intentSender

    internal fun isCurrent(marker: File, session: Int) = marker.exists() && marker.readText() == "$session"

    private fun installFile(context: Context, apk: File) {
        context.marker().delete()
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(apk.getUriCompat(context), ExtensionInstaller.APK_MIME)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivityOrToast(intent)
    }

    internal fun onResult(context: Context, result: Intent) {
        // One given up for a newer one still reports its end
        val session = result.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        if (!isCurrent(context.marker(), session)) return
        installing.value = false
        when (result.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val question = IntentCompat.getParcelableExtra(result, Intent.EXTRA_INTENT, Intent::class.java)
                if (question == null) {
                    installFile(context, apk(context))
                } else {
                    // An earlier question that was left open would come back in place of this one
                    context.startActivityOrToast(
                        question.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
                    )
                }
            }

            PackageInstaller.STATUS_SUCCESS -> {}

            PackageInstaller.STATUS_FAILURE_ABORTED -> context.marker().delete()

            else -> {
                logcat(LogPriority.ERROR) { "Update: ${result.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}" }
                // It says what is wrong
                installFile(context, apk(context))
            }
        }
    }

    /** Android closes the app for its update, and offers no way back into it. */
    internal fun onReplaced(context: Context) {
        val apk = apk(context)
        apk.delete()
        apk.profile().delete()
        if (!context.marker().delete()) return
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return
        context.notify(NOTIFICATION, Notifications.CHANNEL_COMMON) {
            setSmallIcon(eu.kanade.tachiyomi.R.drawable.ic_mihon)
            setContentTitle(context.stringResource(MR.strings.neiro_updated))
            setContentText(context.stringResource(MR.strings.neiro_updated_open))
            setAutoCancel(true)
            setContentIntent(PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE))
        }
    }
}

/** What Android says of the update, and that it is there. */
class SelfUpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            SelfUpdate.onReplaced(context)
        } else {
            SelfUpdate.onResult(context, intent)
        }
    }
}
