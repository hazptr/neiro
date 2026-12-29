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
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/** Runs [AutoTracking] while there is a connection. */
class AutoTrackingWorker(private val context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val auto = context.metroGraph<AutoTrackingGraph>().autoTracking
        when (auto.run()) {
            AutoTracking.Outcome.DONE -> Result.success()
            AutoTracking.Outcome.LATER -> {
                val rest = auto.restsFor
                if (rest > SOONEST) {
                    start(context, ExistingWorkPolicy.APPEND_OR_REPLACE, rest)
                    Result.success()
                } else {
                    Result.retry()
                }
            }
            AutoTracking.Outcome.MORE -> {
                start(context, ExistingWorkPolicy.APPEND_OR_REPLACE)
                Result.success()
            }
            AutoTracking.Outcome.FAILED -> Result.failure()
        }
    }

    companion object {
        private const val TAG = "AutoTracking"

        /** When it tries again for the first time. */
        private val SOONEST = 1.minutes

        /** In place of the one running or waiting to try again: it goes through all that is in line. */
        fun start(context: Context) = start(context, ExistingWorkPolicy.REPLACE)

        private fun start(context: Context, policy: ExistingWorkPolicy, after: Duration = Duration.ZERO) {
            val request = OneTimeWorkRequestBuilder<AutoTrackingWorker>()
                .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, SOONEST.inWholeMinutes, TimeUnit.MINUTES)
                .setInitialDelay(after.inWholeSeconds, TimeUnit.SECONDS)
                .addTag(TAG)
                .build()
            context.workManager.enqueueUniqueWork(TAG, policy, request)
        }

        /** Whether it is at work: without a connection it waits. */
        fun isRunning(context: Context): Flow<Boolean> = context.workManager.getWorkInfosForUniqueWorkFlow(TAG)
            .map { works -> works.any { it.state == WorkInfo.State.RUNNING } }
    }
}
