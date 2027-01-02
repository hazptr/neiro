package neiro.downloads

import android.content.Context
import android.content.pm.ServiceInfo
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import eu.kanade.tachiyomi.data.notification.Notifications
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

@ContributesTo(AppScope::class)
interface OwnDownloadsGraph {
    val ownDownloads: OwnDownloads
}

/** Runs [OwnDownloads]' move, also with the app left or killed. */
class OwnDownloadsWorker(private val context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    @OptIn(FlowPreview::class)
    override suspend fun doWork(): Result {
        val ownDownloads = context.metroGraph<OwnDownloadsGraph>().ownDownloads
        try {
            setForegroundSafely()
            withContext(Dispatchers.IO) {
                coroutineScope {
                    val progress = launch {
                        ownDownloads.state.filterIsInstance<MoveState.Running>().sample(1.seconds).collect {
                            context.notify(ID, notification(it.share))
                        }
                    }
                    try {
                        ownDownloads.run()
                    } finally {
                        progress.cancel()
                    }
                }
            }
        } finally {
            context.cancelNotification(ID)
        }
        return Result.success()
    }

    override suspend fun getForegroundInfo() =
        ForegroundInfo(ID, notification(0f), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)

    private fun notification(share: Float) = context.notificationBuilder(Notifications.CHANNEL_DOWNLOADER_PROGRESS) {
        setSmallIcon(MaterialSymbolsR.drawable.rounded_refresh)
        setContentTitle(context.stringResource(MR.strings.neiro_migration_moving))
        setProgress(STEPS, (share * STEPS).toInt(), share == 0f)
        setOngoing(true)
        setOnlyAlertOnce(true)
    }.build()

    companion object {
        private const val TAG = "OwnDownloads"
        private const val ID = -214
        private const val STEPS = 1000

        /** In place of the one running, which may be on its way to another folder: it goes on where that one was. */
        fun start(workManager: WorkManager) {
            val request = OneTimeWorkRequestBuilder<OwnDownloadsWorker>().addTag(TAG).build()
            workManager.enqueueUniqueWork(TAG, ExistingWorkPolicy.REPLACE, request)
        }
    }
}
