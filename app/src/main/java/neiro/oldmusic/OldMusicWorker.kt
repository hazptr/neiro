package neiro.oldmusic

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.util.system.cancelNotification
import eu.kanade.tachiyomi.util.system.notificationBuilder
import eu.kanade.tachiyomi.util.system.notify
import eu.kanade.tachiyomi.util.system.setForegroundSafely
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mihon.core.metro.metroGraph
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.i18n.MR
import kotlin.time.Duration.Companion.seconds
import mihon.icons.materialsymbols.R as MaterialSymbolsR

/** Runs [OldMusic]'s conversion, also with the app left or killed. */
class OldMusicWorker(private val context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    @OptIn(FlowPreview::class)
    override suspend fun doWork(): Result {
        val oldMusic = context.metroGraph<OldMusicGraph>().oldMusic
        val stops = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = oldMusic.stop()
        }
        ContextCompat.registerReceiver(context, stops, IntentFilter(STOP), ContextCompat.RECEIVER_NOT_EXPORTED)
        try {
            setForegroundSafely()
            withContext(Dispatchers.IO) {
                coroutineScope {
                    val progress = launch {
                        oldMusic.line.filterIsInstance<OldMusicLine.Running>().sample(1.seconds).collect {
                            context.notify(ID_RUNNING, notification(it))
                        }
                    }
                    try {
                        oldMusic.run()
                    } finally {
                        progress.cancel()
                    }
                }
            }
        } finally {
            context.unregisterReceiver(stops)
            context.cancelNotification(ID_RUNNING)
        }
        return Result.success()
    }

    override suspend fun getForegroundInfo() = ForegroundInfo(
        ID_RUNNING,
        notification(null),
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
    )

    private fun notification(line: OldMusicLine.Running?) =
        context.notificationBuilder(Notifications.CHANNEL_DOWNLOADER_PROGRESS) {
            setSmallIcon(MaterialSymbolsR.drawable.rounded_refresh)
            setContentTitle(context.stringResource(MR.strings.neiro_old_music_running))
            if (line != null) {
                setContentText(context.stringResource(MR.strings.neiro_updates_progress, line.at, line.total))
            }
            setProgress(STEPS, ((line?.share ?: 0f) * STEPS).toInt(), line == null)
            setOngoing(true)
            setOnlyAlertOnce(true)
            setContentIntent(opening(context, showsSheet = false))
            addAction(
                MaterialSymbolsR.drawable.rounded_close,
                context.stringResource(MR.strings.migrationListScreen_exitDialog_stopLabel),
                PendingIntent.getBroadcast(
                    context,
                    0,
                    Intent(STOP).setPackage(context.packageName),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
        }.build()

    companion object {
        /** Extra of a notification's intent: show what failed. */
        internal const val EXTRA_SHOW = "neiro.show_old_music"

        private const val TAG = "OldMusic"
        private const val STOP = "neiro.STOP_OLD_MUSIC"
        private const val ID_RUNNING = -212
        private const val ID_ENDED = -213
        private const val STEPS = 1000

        fun start(workManager: WorkManager) {
            // After one that is just being stopped
            val request = OneTimeWorkRequestBuilder<OldMusicWorker>().addTag(TAG).build()
            workManager.enqueueUniqueWork(TAG, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }

        fun stop(workManager: WorkManager) {
            workManager.cancelUniqueWork(TAG)
        }

        internal fun seen(context: Context) = context.cancelNotification(ID_ENDED)

        internal fun notifyEnd(context: Context, text: String, showsSheet: Boolean) =
            context.notify(ID_ENDED, Notifications.CHANNEL_DOWNLOADER_ERROR) {
                setSmallIcon(MaterialSymbolsR.drawable.rounded_filled_warning)
                setContentTitle(text)
                setContentIntent(opening(context, showsSheet))
                setAutoCancel(true)
            }

        private fun opening(context: Context, showsSheet: Boolean): PendingIntent = PendingIntent.getActivity(
            context,
            if (showsSheet) ID_ENDED else ID_RUNNING,
            Intent(context, MainActivity::class.java)
                .setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(EXTRA_SHOW, showsSheet),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
