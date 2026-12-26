package neiro.covers

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import coil3.fetch.SourceFetchResult
import coil3.imageLoader
import coil3.request.Options
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import mihon.app.di.appGraph
import mihon.core.metro.metroGraph
import tachiyomi.core.common.util.system.ImageUtil
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.asMangaCover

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
