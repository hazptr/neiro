package neiro.covers

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkerParameters
import coil3.fetch.SourceFetchResult
import coil3.imageLoader
import coil3.request.Options
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import eu.kanade.tachiyomi.util.system.workManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import mihon.app.di.appGraph
import mihon.core.metro.metroGraph
import neiro.details.LinkedCovers
import neiro.details.LinkedCoversGraph
import tachiyomi.core.common.util.system.ImageUtil
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.asMangaCover
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.toJavaDuration

/**
 * Stores the library's covers that aren't yet, through Mihon's fetcher and undecoded ([CoverLoading]). Android ends it
 * after ten minutes and starts it again later, as it does when the app is killed: it then goes on with what is left. So
 * it needs no notification.
 */
class LibraryCoversWorker(private val context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val getManga = context.metroGraph<LibraryCoversGraph>().getManga
        CoverLoading(
            library = context.appGraph.getFavorites::await,
            current = getManga::await,
            coverCache = context.appGraph.coverCache,
            fetch = ::fetch,
            isImage = { ImageUtil.findImageType(it::inputStream) != null },
        ).run(inputData.getLongArray(LibraryCovers.SOURCES)?.toSet(), runAttemptCount)
        Result.success()
    }

    private suspend fun fetch(manga: Manga) {
        val loader = context.imageLoader
        val (fetcher) = loader.components.newFetcher(manga.asMangaCover(), Options(context), loader)!!
        (fetcher.fetch() as? SourceFetchResult)?.source?.close()
    }
}

@ContributesTo(AppScope::class)
interface LibraryCoversGraph {
    val getManga: GetManga
}

/** Runs [LinkedCovers] on the connections [LibraryCovers] may use, and again later while a site can't be reached. */
class LinkedCoversWorker(private val context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val isDone = context.metroGraph<LinkedCoversGraph>().linkedCovers.load()
        // Not forever; the app's next start asks again
        if (isDone || runAttemptCount >= MOST_ATTEMPTS) Result.success() else Result.retry()
    }

    companion object {
        private const val NAME = "LinkedCovers"
        private const val MOST_ATTEMPTS = 12

        /** In place of one that runs or waits to try again: it goes through all there is. */
        fun start(context: Context) = start(context, ExistingWorkPolicy.REPLACE)

        /** The sources [new] are there: loads what only they can. */
        fun onSources(context: Context, new: Set<Long>) {
            context.metroGraph<LinkedCoversGraph>().linkedCovers.onSources(context, new)
        }

        /** As [start], once the sources that arrive together are there. */
        fun startSoon(context: Context) = start(context, ExistingWorkPolicy.REPLACE, after = LibraryCovers.SETTLE)

        /** At the app's start: what still waits keeps its time. */
        suspend fun goOn(context: Context) {
            val covers = context.metroGraph<LinkedCoversGraph>().linkedCovers
            if (covers.isAnyMissing()) start(context, ExistingWorkPolicy.KEEP)
        }

        private fun start(context: Context, policy: ExistingWorkPolicy, after: Duration = Duration.ZERO) {
            val request = OneTimeWorkRequestBuilder<LinkedCoversWorker>()
                .setConstraints(LibraryCovers.constraints(context))
                .setInitialDelay(after.toJavaDuration())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .build()
            context.workManager.enqueueUniqueWork(NAME, policy, request)
        }
    }
}
