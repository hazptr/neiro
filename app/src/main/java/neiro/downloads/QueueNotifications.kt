package neiro.downloads

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import dev.icerock.moko.resources.StringResource
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import eu.kanade.tachiyomi.core.security.SecurityPreferences
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.data.notification.NotificationHandler
import eu.kanade.tachiyomi.data.notification.NotificationReceiver
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.util.system.cancelNotification
import eu.kanade.tachiyomi.util.system.notificationManager
import eu.kanade.tachiyomi.util.system.notify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import mihon.core.metro.metroGraph
import neiro.library.HiddenSeries
import neiro.look.dotted
import tachiyomi.core.common.Constants
import tachiyomi.core.common.i18n.pluralStringResource
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import mihon.icons.materialsymbols.R as MaterialSymbolsR

/** The queue's notifications as Android has them. */
internal class QueueNotifications(private val context: Context, private val preferences: SecurityPreferences) :
    QueueNotices {

    override fun show(stop: QueueStatus, left: List<Download>, isQuiet: Boolean) {
        val text = stop.text ?: return
        val wait = (stop as? QueueStatus.Waiting)?.wait
        val needsUser = wait == QueueWait.SPACE || wait == QueueWait.FOLDER
        val channel = if (needsUser) {
            Notifications.CHANNEL_DOWNLOADER_ERROR
        } else {
            Notifications.CHANNEL_DOWNLOADER_PROGRESS
        }
        val count = HiddenSeries.notifiable(left) { it.manga.id }.size
        context.notify(STATE, channel) {
            setSmallIcon(
                if (needsUser) {
                    MaterialSymbolsR.drawable.rounded_filled_warning
                } else {
                    MaterialSymbolsR.drawable.rounded_filled_pause
                },
            )
            setContentTitle(context.stringResource(text))
            if (count > 0) {
                setContentText(context.pluralStringResource(MR.plurals.download_queue_summary, count, count))
            }
            setOnlyAlertOnce(true)
            setSilent(isQuiet)
            setContentIntent(NotificationHandler.openDownloadManagerPendingActivity(context))
            when (wait) {
                QueueWait.FOLDER -> action(MR.strings.neiro_setup_choose, open(EXTRA_PICK))

                QueueWait.SPACE -> action(MR.strings.neiro_explorer_manage, open(EXTRA_FREE_UP, isQueue = false))

                QueueWait.WIFI ->
                    action(MR.strings.neiro_queue_use_mobile_data, QueueReceiver.intent(context, QueueReceiver.MOBILE))

                else -> Unit
            }
            if (stop.needsResume && wait != QueueWait.FOLDER) {
                action(MR.strings.action_resume, NotificationReceiver.resumeDownloadsPendingBroadcast(context))
            }
            action(MR.strings.action_cancel_all, NotificationReceiver.clearDownloadsPendingBroadcast(context))
        }
    }

    override fun isShown() = isShown(STATE)

    override fun cancel() = context.cancelNotification(STATE)

    override fun showFailed(failed: List<FailedNote>) {
        val one = failed.singleOrNull()
        val isNamed = !preferences.hideNotificationContent.get() && failed.none { HiddenSeries.isLocked(it.mangaId) }
        context.notify(FAILED, Notifications.CHANNEL_DOWNLOADER_ERROR) {
            setSmallIcon(MaterialSymbolsR.drawable.rounded_filled_warning)
            if (isNamed && one != null) {
                val reason = one.reason?.takeIf { it.isNotBlank() } ?: context.stringResource(MR.strings.unknown_error)
                setContentTitle("${one.series}: ${one.chapter}")
                setContentText(reason)
                setStyle(NotificationCompat.BigTextStyle().bigText(reason))
            } else {
                val title = context.pluralStringResource(MR.plurals.neiro_queue_failed, failed.size, failed.size)
                setContentTitle(title)
                if (isNamed) {
                    setContentText(failed.first().line)
                    val style = NotificationCompat.InboxStyle()
                    failed.take(LINES).forEach { style.addLine(it.line) }
                    if (failed.size > LINES) style.addLine("+${failed.size - LINES}")
                    setStyle(style)
                }
            }
            setOnlyAlertOnce(true)
            setAutoCancel(true)
            setContentIntent(open(EXTRA_FAILED))
            val retry = QueueReceiver.intent(context, QueueReceiver.RETRY) {
                putExtra(QueueReceiver.CHAPTERS, failed.map { it.chapterId }.toLongArray())
            }
            action(MR.strings.action_retry, retry)
            if (isNamed && one != null) {
                action(
                    MR.strings.action_show_manga,
                    NotificationReceiver.openEntryPendingActivity(context, one.mangaId),
                )
            }
        }
    }

    override fun isFailedShown() = isShown(FAILED)

    override fun cancelFailed() = context.cancelNotification(FAILED)

    private val FailedNote.line get() = listOf(series, chapter).dotted()

    private fun isShown(id: Int) = context.notificationManager.activeNotifications.any { it.id == id }

    private fun NotificationCompat.Builder.action(text: StringResource, intent: PendingIntent) {
        addAction(0, context.stringResource(text), intent)
    }

    /** Opens the app with [extra], which `DownloadFolderHost` takes; at the queue when [isQueue]. */
    private fun open(extra: String, isQueue: Boolean = true): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            if (isQueue) action = Constants.SHORTCUT_DOWNLOADS
            putExtra(extra, true)
        }
        return PendingIntent.getActivity(
            context,
            extra.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        /** Extra of an intent: opens the folder picker. */
        const val EXTRA_PICK = "neiro.pick_download_folder"

        /** Extra of an intent: opens Manage downloads. */
        const val EXTRA_FREE_UP = "neiro.free_up"

        /** Extra of an intent for the queue: with what failed listed. */
        const val EXTRA_FAILED = "neiro.queue_failed"

        private const val STATE = -211
        private const val FAILED = -215

        /** As many as an open notification has room for, with one for the rest. */
        private const val LINES = 5
    }
}

@ContributesTo(AppScope::class)
interface QueueReceiverGraph {
    val downloadManager: DownloadManager
    val downloadQueue: DownloadQueue
}

/** What the notifications of the queue do without opening the app. */
class QueueReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val graph = context.metroGraph<QueueReceiverGraph>()
        val result = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                graph.downloadQueue.awaitRestored()
                when (intent.action) {
                    MOBILE -> graph.downloadManager.useMobileData()

                    RETRY -> {
                        // Also one left from an earlier process
                        graph.downloadQueue.notes.dropFailed()
                        graph.downloadManager.retryDownloads(intent.getLongArrayExtra(CHAPTERS)?.toList())
                    }
                }
            } finally {
                result.finish()
            }
        }
    }

    companion object {
        const val RETRY = "neiro.queue.RETRY"
        const val MOBILE = "neiro.queue.MOBILE_DATA"
        const val CHAPTERS = "chapters"

        internal fun intent(context: Context, action: String, extras: Intent.() -> Unit = {}): PendingIntent =
            PendingIntent.getBroadcast(
                context,
                0,
                Intent(context, QueueReceiver::class.java).setAction(action).apply(extras),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
    }
}
