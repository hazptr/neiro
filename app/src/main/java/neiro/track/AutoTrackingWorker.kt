package neiro.track

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkInfo
import androidx.work.WorkerParameters
import eu.kanade.tachiyomi.util.system.workManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.withIndex
import kotlinx.coroutines.withContext
import mihon.core.metro.metroGraph
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** Runs [AutoTracking] while there is a connection. */
class AutoTrackingWorker(private val context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val auto = context.metroGraph<AutoTrackingGraph>().autoTracking
        when (auto.run()) {
            AutoTracking.Outcome.DONE -> Result.success()

            AutoTracking.Outcome.LATER -> {
                val rest = auto.restsFor
                if (rest > SOONEST) {
                    WORK.start(context, ExistingWorkPolicy.APPEND_OR_REPLACE, rest)
                    Result.success()
                } else {
                    Result.retry()
                }
            }

            AutoTracking.Outcome.MORE -> {
                WORK.start(context, ExistingWorkPolicy.APPEND_OR_REPLACE)
                Result.success()
            }

            AutoTracking.Outcome.FAILED -> Result.failure()
        }
    }

    companion object {
        private val WORK = OnlineWork("AutoTracking", AutoTrackingWorker::class.java)

        /** In place of the one running or waiting to try again: it goes through all that is in line. */
        fun start(context: Context) = WORK.start(context, ExistingWorkPolicy.REPLACE)

        /** Whether it is at work: without a connection it waits. */
        fun isRunning(context: Context): Flow<Boolean> = WORK.isRunning(context)
    }
}

/** Runs [MetadataRefresh] while there is a connection. */
class MetadataRefreshWorker(private val context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        when (context.metroGraph<AutoTrackingGraph>().metadataRefresh.run()) {
            AutoTracking.Outcome.MORE -> {
                WORK.start(context, ExistingWorkPolicy.APPEND_OR_REPLACE)
                Result.success()
            }

            AutoTracking.Outcome.LATER -> Result.retry()

            AutoTracking.Outcome.DONE, AutoTracking.Outcome.FAILED -> Result.success()
        }
    }

    companion object {
        private val WORK = OnlineWork("MetadataRefresh", MetadataRefreshWorker::class.java)

        fun start(context: Context) = WORK.start(context, ExistingWorkPolicy.REPLACE)

        /** Starts it unless it runs or waits already. */
        fun goOn(context: Context) = WORK.start(context, ExistingWorkPolicy.KEEP)

        fun cancel(context: Context) = WORK.cancel(context)

        fun isRunning(context: Context): Flow<Boolean> = WORK.isRunning(context)
    }
}

/** When work tries again for the first time. */
private val SOONEST = 1.minutes

private val BETWEEN_WORKS = 2.seconds

/** The one work called [name], which only runs while there is a connection. */
private class OnlineWork(private val name: String, private val worker: Class<out CoroutineWorker>) {

    fun start(context: Context, policy: ExistingWorkPolicy, after: Duration = Duration.ZERO) {
        val request = OneTimeWorkRequest.Builder(worker)
            .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, SOONEST.inWholeMinutes, TimeUnit.MINUTES)
            .setInitialDelay(after.inWholeSeconds, TimeUnit.SECONDS)
            .addTag(name)
            .build()
        context.workManager.enqueueUniqueWork(name, policy, request)
    }

    fun cancel(context: Context) {
        context.workManager.cancelUniqueWork(name)
    }

    fun isRunning(context: Context): Flow<Boolean> = context.workManager.getWorkInfosForUniqueWorkFlow(name)
        .map { works -> works.any { it.state == WorkInfo.State.RUNNING } }
}

/** Whether work runs, without the moments between one and the next: it starts anew whenever something is added. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun Flow<Boolean>.withoutGaps(): Flow<Boolean> = distinctUntilChanged().withIndex()
    .transformLatest { (at, isRunning) ->
        if (!isRunning && at > 0) delay(BETWEEN_WORKS)
        emit(isRunning)
    }
