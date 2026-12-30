package neiro.migration

import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.data.download.DownloadCache
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.data.download.Downloader
import eu.kanade.tachiyomi.source.Source
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import neiro.downloads.FolderKey
import neiro.downloads.FolderLocks
import neiro.downloads.FolderRef
import neiro.downloads.isCbz
import neiro.downloads.withoutCbz
import tachiyomi.domain.manga.model.Manga
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Mihon's writers of a series' download folder take its lock here, the one [DownloadFiles] moves take, so a move never
 * meets a download, delete or rename of the same folder half way. Each is one hook line in Mihon (see PORTING.md).
 */
object DownloadFolders {

    /** The locks of the download folders, for the whole app. */
    val locks = FolderLocks()

    private fun key(provider: DownloadProvider, source: Source, title: String) =
        FolderKey(provider.getSourceDirName(source), provider.getMangaDirName(title))

    /** Runs [block] in [context] holding the lock of [source]'s download folder for [title]. */
    suspend fun <T> series(
        provider: DownloadProvider,
        source: Source,
        title: String,
        context: CoroutineContext = EmptyCoroutineContext,
        block: suspend CoroutineScope.() -> T,
    ): T = locks.withFolders(listOf(key(provider, source, title))) { withContext(context, block) }

    /** As [series] when [lock], else [block] without it (it runs inside a caller holding the lock). */
    suspend fun <T> seriesIf(
        lock: Boolean,
        provider: DownloadProvider,
        source: Source,
        title: String,
        context: CoroutineContext = EmptyCoroutineContext,
        block: suspend CoroutineScope.() -> T,
    ): T = if (lock) series(provider, source, title, context, block) else withContext(context, block)

    /**
     * Mihon's rename of [source]'s folder for [title] to the one for [newTitle], as [block]. It follows a title already
     * saved, so it isn't cancelled with its caller, also while it waits for a move of the folder to finish.
     */
    suspend fun <T> renamingSeries(
        provider: DownloadProvider,
        source: Source,
        title: String,
        newTitle: String,
        context: CoroutineContext = EmptyCoroutineContext,
        block: suspend CoroutineScope.() -> T,
    ): T = withContext(NonCancellable) {
        val sourceName = provider.getSourceDirName(source)
        migrationGraph().downloadFiles.renamingSeries(
            FolderRef(sourceName, provider.getMangaDirName(title)),
            FolderRef(sourceName, provider.getMangaDirName(newTitle)),
        ) { withContext(context, block) }
    }

    /** [cache] has again the [files] a delete left in [dir], [manga]'s folder, by the names its renewal gives. */
    suspend fun left(files: List<UniFile>, dir: UniFile, manga: Manga, cache: DownloadCache) = files.forEach { file ->
        val name = file.name?.takeUnless { it.startsWith('.') || it.endsWith(Downloader.TMP_DIR_SUFFIX) }
        if (name != null && (name.isCbz || !file.isFile)) cache.addChapter(name.withoutCbz, dir, manga)
    }

    /** Mihon's rename of [oldSource]'s download folder to [newSource]'s, as [block]; not cancelled, as [renamingSeries]. */
    suspend fun <T> renamingSource(
        provider: DownloadProvider,
        oldSource: Source,
        newSource: Source,
        context: CoroutineContext = EmptyCoroutineContext,
        block: suspend CoroutineScope.() -> T,
    ): T = withContext(NonCancellable) {
        migrationGraph().downloadFiles.renamingSource(
            provider.getSourceDirName(oldSource),
            provider.getSourceDirName(newSource),
        ) { withContext(context, block) }
    }
}
