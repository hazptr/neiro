package neiro.setup

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.util.system.getParcelableExtraCompat
import mihon.core.navigation.Navigator
import mihon.core.navigation.RestoreBackupRoute

/** What opens the app from outside while a restore is over it, and backups shared by another app. */
object RestoreIntents {

    private const val BACKUP_TYPE = "application/x-protobuf+gzip"

    /** What was opened meanwhile, the last of it. */
    private var kept: Intent? = null

    /**
     * Whether [intent] needs nothing more: a link, a shortcut or a widget waits until the restore's end was seen, another
     * backup doesn't. Without a restore a shared backup goes where Mihon opens a file.
     */
    fun takes(intent: Intent, navigator: Navigator): Boolean {
        val shared = intent.sharedBackup()
        if (Restore.instance.isOpen) {
            val isBackup = shared != null || intent.data.toString().endsWith(".tachibk")
            if (!isBackup && intent.action != null && intent.action != Intent.ACTION_MAIN) kept = intent
            return true
        }
        navigator.replaceAll(RestoreBackupRoute((shared ?: return false).toString()))
        return true
    }

    /** Opens what waited. */
    internal fun goOn(context: Context) {
        val intent = kept ?: return
        kept = null
        context.startActivity(intent.setClass(context, MainActivity::class.java).addFlags(FLAGS))
    }

    /** The reader, which a notification opens by itself, makes way for the restore's page. */
    fun closes(reader: Activity): Boolean {
        if (!Restore.instance.isOpen) return false
        reader.startActivity(Intent(reader, MainActivity::class.java).addFlags(FLAGS))
        reader.finish()
        return true
    }

    fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addFlags(FLAGS),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun Intent.sharedBackup(): Uri? =
        if (action == Intent.ACTION_SEND && type == BACKUP_TYPE) getParcelableExtraCompat(Intent.EXTRA_STREAM) else null

    private const val FLAGS = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
}
