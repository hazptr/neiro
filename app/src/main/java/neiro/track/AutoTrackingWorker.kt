package neiro.track

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkerParameters
import eu.kanade.tachiyomi.util.system.workManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import mihon.core.metro.metroGraph
import java.util.concurrent.TimeUnit

/** Runs [AutoTracking] while there is a connection. */
class AutoTrackingWorker(private val context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        when (context.metroGraph<AutoTrackingGraph>().autoTracking.run()) {
            AutoTracking.Outcome.DONE -> Result.success()
            AutoTracking.Outcome.LATER -> Result.retry()
            AutoTracking.Outcome.MORE -> {
                start(context, ExistingWorkPolicy.APPEND_OR_REPLACE)
                Result.success()
            }
            AutoTracking.Outcome.FAILED -> Result.failure()
        }
    }

    companion object {
        private const val TAG = "AutoTracking"

        /** In place of the one running or waiting to try again: it goes through all that is in line. */
        fun start(context: Context) = start(context, ExistingWorkPolicy.REPLACE)

        private fun start(context: Context, policy: ExistingWorkPolicy) {
            val request = OneTimeWorkRequestBuilder<AutoTrackingWorker>()
                .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .addTag(TAG)
                .build()
            context.workManager.enqueueUniqueWork(TAG, policy, request)
        }

        /** Whether it is at work: without a connection it waits. */
        fun isRunning(context: Context): Flow<Boolean> = context.workManager.getWorkInfosForUniqueWorkFlow(TAG)
            .map { works -> works.any { it.state == WorkInfo.State.RUNNING } }
    }
}
