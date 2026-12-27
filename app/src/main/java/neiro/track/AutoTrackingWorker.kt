package neiro.track

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkerParameters
import eu.kanade.tachiyomi.util.system.workManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import mihon.core.metro.metroGraph
import java.util.concurrent.TimeUnit

/** Runs [AutoTracking] while there is a connection. What still fails after [TRIES] waits for the next chapter read. */
class AutoTrackingWorker(private val context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val tracking = context.metroGraph<AutoTrackingGraph>().autoTracking
        when {
            tracking.run() -> Result.success()
            runAttemptCount + 1 < TRIES -> Result.retry()
            else -> {
                tracking.giveUp()
                Result.failure()
            }
        }
    }

    companion object {
        private const val TAG = "AutoTracking"
        private const val TRIES = 5

        /** In place of the one running or waiting to try again: it goes through all that is in line. */
        fun start(context: Context) {
            val request = OneTimeWorkRequestBuilder<AutoTrackingWorker>()
                .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .addTag(TAG)
                .build()
            context.workManager.enqueueUniqueWork(TAG, ExistingWorkPolicy.REPLACE, request)
        }
    }
}
