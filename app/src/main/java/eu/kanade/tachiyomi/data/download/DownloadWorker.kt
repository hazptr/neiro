package eu.kanade.tachiyomi.data.download

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.lifecycle.asFlow
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.zacsweers.metro.Inject
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.util.system.notificationBuilder
import eu.kanade.tachiyomi.util.system.setForegroundSafely
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import mihon.app.di.AppGraph
import mihon.core.metro.metroGraph
import tachiyomi.i18n.R
import java.util.concurrent.TimeUnit

/**
 * This worker owns the lifecycle of the downloader: it starts the downloader and stops it when the
 * worker is stopped by the system or there's no suitable network available.
 */
class DownloadWorker(context: Context, workerParams: WorkerParameters) : CoroutineWorker(context, workerParams) {

    private val graph: AppGraph = context.metroGraph()

    @Inject private lateinit var downloader: Downloader

    @Inject private lateinit var neiroQueue: neiro.downloads.DownloadQueue

    init {
        graph.inject(this)
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val notification = applicationContext.notificationBuilder(Notifications.CHANNEL_DOWNLOADER_PROGRESS) {
            setContentTitle(applicationContext.getString(R.string.download_notifier_downloader_title))
            setSmallIcon(android.R.drawable.stat_sys_download)
        }.build()
        return ForegroundInfo(
            Notifications.ID_DOWNLOAD_CHAPTER_PROGRESS,
            notification,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                0
            },
        )
    }

    override suspend fun doWork(): Result = neiro.downloads.QueueWork(
        downloader = downloader,
        queue = neiroQueue,
        isStopped = ::isStopped,
        whyStopped = {
            val isTold = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            neiro.downloads.QueueWork.endOf(if (isTold) stopReason else WorkInfo.STOP_REASON_UNKNOWN) {
                WorkManager.getInstance(applicationContext).getWorkInfosForUniqueWorkFlow(TAG).first()
                    .any { it.id == id && !it.state.isFinished }
            }
        },
        toForeground = { setForegroundSafely() },
        restart = { start(applicationContext, neiroQueue) },
        // Up to Android 8 the system can't wait for Wi-Fi
        isForWifi = WIFI in tags || Build.VERSION.SDK_INT < Build.VERSION_CODES.P,
    ).run()

    companion object {
        private const val TAG = "Downloader"
        private const val WIFI = "DownloaderWifi"

        fun start(context: Context, neiroQueue: neiro.downloads.DownloadQueue) {
            WorkManager.getInstance(context)
                .enqueueUniqueWork(TAG, ExistingWorkPolicy.REPLACE, request(neiroQueue))
        }

        internal fun request(neiroQueue: neiro.downloads.DownloadQueue): OneTimeWorkRequest {
            val isForWifi = neiroQueue.needsWifi
            return OneTimeWorkRequestBuilder<DownloadWorker>()
                .addTag(TAG)
                .apply { if (isForWifi) addTag(WIFI) }
                .setConstraints(neiroQueue.constraints(isForWifi))
                // Counted from the start of the work, for each time the system stopped it: doubled, that is soon hours
                .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
                .build()
        }

        fun isRunningFlow(context: Context): Flow<Boolean> {
            return WorkManager.getInstance(context)
                .getWorkInfosForUniqueWorkLiveData(TAG)
                .asFlow()
                .map { list -> list.count { it.state == WorkInfo.State.RUNNING } == 1 }
        }
    }
}
