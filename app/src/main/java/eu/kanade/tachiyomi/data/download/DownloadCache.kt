package eu.kanade.tachiyomi.data.download

import android.content.Context
import android.util.AtomicFile
import androidx.core.net.toUri
import androidx.core.util.writeBytes
import com.hippo.unifile.UniFile
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.source.Source
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Contextual
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.protobuf.ProtoBuf
import logcat.LogPriority
import mihon.core.metro.AppCoroutineScope
import neiro.details.sourceTitle
import neiro.downloads.filesOf
import neiro.downloads.folderKey
import neiro.downloads.listed
import tachiyomi.core.common.storage.extension
import tachiyomi.core.common.storage.nameWithoutExtension
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.domain.storage.service.StorageManager
import java.io.File
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * Cache where we dump the downloads directory from the filesystem. This class is needed because
 * directory checking is expensive and it slows down the app. The cache is invalidated by the time
 * defined in [renewInterval] as we don't have any control over the filesystem and the user can
 * delete the folders at any time without the app noticing.
 */
@Inject
@SingleIn(AppScope::class)
class DownloadCache(
    @AppCoroutineScope private val scope: CoroutineScope,
    private val context: Context,
    private val provider: DownloadProvider,
    private val sourceManager: SourceManager,
    private val storageManager: StorageManager,
) {

    private val _changes: Channel<Unit> = Channel(Channel.UNLIMITED)
    val changes = _changes.receiveAsFlow()
        .onStart { emit(Unit) }
        .shareIn(scope, SharingStarted.Lazily, 1)

    /**
     * The interval after which this cache should be invalidated. 1 hour shouldn't cause major
     * issues, as the cache is only used for UI feedback.
     */
    private val renewInterval = 1.hours

    /**
     * The last time the cache was refreshed, or null when it has to be.
     */
    private var lastRenew: Instant? = null
    private var renewalJob: Job? = null
    private val initJob: Job

    private val _isInitializing = MutableStateFlow(false)
    val isInitializing = _isInitializing
        .debounce(1.seconds) // Don't notify if it finishes quickly enough
        .stateIn(scope, SharingStarted.WhileSubscribed(), false)

    private val diskCacheFile: AtomicFile
        get() = AtomicFile(File(context.cacheDir, "dl_index_cache_v3"))

    private val protoBuf = ProtoBuf {
        serializersModule = SerializersModule {
            // Registered as non-null, but decodes an unresolvable uri to null so only that dir is dropped
            @Suppress("UNCHECKED_CAST")
            contextual(UniFile::class, UniFileAsStringSerializer(context) as KSerializer<UniFile>)
        }
    }

    private val rootDownloadsDirMutex = Mutex()

    @Volatile
    private var rootDownloadsDir = RootDirectory(null)

    init {
        // Attempt to read cache file
        initJob = scope.launch(Dispatchers.IO) {
            rootDownloadsDirMutex.withLock {
                provider.neiroIndex.load()
                try {
                    if (diskCacheFile.baseFile.exists()) {
                        val diskCache = diskCacheFile.openRead().use {
                            protoBuf.decodeFromByteArray<RootDirectory>(it.readBytes())
                        }
                        rootDownloadsDir = diskCache
                        // Neiro: an index not built from a listing of the downloads folder is rebuilt on first use
                        if (diskCache.listed) lastRenew = Clock.System.now()
                    }
                } catch (e: Throwable) {
                    logcat(LogPriority.ERROR, e) { "Failed to initialize from disk cache" }
                    diskCacheFile.delete()
                }
            }
        }

        storageManager.changes
            .onEach { invalidateCache() }
            .launchIn(scope)
    }

    /**
     * Returns the ids of the downloaded chapters among the given chapters of one manga.
     *
     * @param chapters the chapters to query, all of the same manga.
     * @param mangaTitle the title of the manga to query.
     * @param sourceId the id of the source of the chapters.
     */
    fun getDownloadedChapterIds(chapters: List<Chapter>, mangaTitle: String, sourceId: Long, url: String): Set<Long> {
        renewCache()

        val mangaDir = rootDownloadsDir.sourceDirs[sourceId]?.mangaDirs?.get(provider.getMangaDirName(mangaTitle))
        if (mangaDir == null || mangaDir.chapterDirs.isEmpty()) return emptySet()

        return chapters
            .filter { provider.filesOf(it, sourceId, url, mangaDir.neiroKey, mangaDir.chapterDirs).isNotEmpty() }
            .mapTo(HashSet()) { it.id }
    }

    /**
     * Returns true if the chapter is downloaded.
     *
     * @param chapterName the name of the chapter to query.
     * @param chapterScanlator scanlator of the chapter to query
     * @param chapterUrl the url of the chapter to query
     * @param mangaTitle the title of the manga to query.
     * @param sourceId the id of the source of the chapter.
     */
    fun isChapterDownloaded(
        chapterName: String,
        chapterScanlator: String?,
        chapterUrl: String,
        mangaTitle: String,
        sourceId: Long,
    ): Boolean {
        renewCache()

        val sourceDir = rootDownloadsDir.sourceDirs[sourceId]
        if (sourceDir != null) {
            val mangaDir = sourceDir.mangaDirs[provider.getMangaDirName(mangaTitle)]
            if (mangaDir != null) {
                return with(mangaDir) {
                    provider.filesOf(chapterName, chapterScanlator, chapterUrl, sourceId, null, neiroKey, chapterDirs)
                }.isNotEmpty()
            }
        }
        return false
    }

    /** The chapter names indexed in the manga's folder; null when the index has no such folder (Neiro). */
    fun chapterDirNames(mangaTitle: String, sourceId: Long): Set<String>? =
        rootDownloadsDir.sourceDirs[sourceId]?.mangaDirs?.get(provider.getMangaDirName(mangaTitle))?.chapterDirs

    /** Every indexed series folder's chapter names, by source id and folder name (Neiro). */
    fun folders(): Map<Long, Map<String, Set<String>>> =
        rootDownloadsDir.sourceDirs.mapValues { (_, dir) -> dir.mangaDirs.mapValues { it.value.chapterDirs } }

    /** Whether the index has every download: each folder could be listed, or was in the index before (Neiro). */
    val rootListed: Boolean
        get() = rootDownloadsDir.listed

    /** What was in the downloads folder when it was last listed, hidden files too (Neiro). */
    val rootNames: Set<String>
        get() = rootDownloadsDir.names

    /** Waits until the index has been read from disk, if there is one (Neiro). */
    suspend fun awaitRead() = initJob.join()

    /** Waits until the index has been read from disk or, without one, built (Neiro). */
    suspend fun awaitIndex() {
        initJob.join()
        renewCache()
        if (lastRenew == null) renewalJob?.join()
    }

    /**
     * Returns the amount of downloaded chapters.
     */
    fun getTotalDownloadCount(): Int {
        renewCache()

        // The disk index stores a folder shared by several ids once per id
        return rootDownloadsDir.sourceDirs.values.distinctBy { it.dir?.uri }.sumOf { sourceDir ->
            sourceDir.mangaDirs.values.sumOf { mangaDir ->
                mangaDir.chapterDirs.size
            }
        }
    }

    /**
     * Returns the amount of downloaded chapters for a manga.
     *
     * @param manga the manga to check.
     */
    fun getDownloadCount(manga: Manga): Int {
        renewCache()

        val sourceDir = rootDownloadsDir.sourceDirs[manga.source]
        if (sourceDir != null) {
            val mangaDir = sourceDir.mangaDirs[provider.getMangaDirName(manga.sourceTitle)]
            if (mangaDir != null) {
                return provider.neiroIndex.count(mangaDir.neiroKey, mangaDir.chapterDirs, manga)
            }
        }
        return 0
    }

    /**
     * Returns the amount of downloaded chapters for each of the given manga, keyed by manga id.
     *
     * @param manga the manga to check.
     */
    fun getDownloadCounts(manga: List<Manga>): Map<Long, Int> {
        renewCache()

        val sourceDirs = rootDownloadsDir.sourceDirs
        return manga.associate {
            val mangaDirs = sourceDirs[it.source]?.mangaDirs
            // Building the directory name is the costly part, so it's skipped for sources without downloads
            val mangaDir = if (mangaDirs.isNullOrEmpty()) {
                null
            } else {
                mangaDirs[provider.getMangaDirName(it.sourceTitle)]
            }
            it.id to (mangaDir?.run { provider.neiroIndex.count(neiroKey, chapterDirs, it) } ?: 0)
        }
    }

    /**
     * Adds a chapter that has just been download to this cache.
     *
     * @param chapterDirName the downloaded chapter's directory name.
     * @param mangaUniFile the directory of the manga.
     * @param manga the manga of the chapter.
     */
    suspend fun addChapter(chapterDirName: String, mangaUniFile: UniFile, manga: Manga) {
        rootDownloadsDirMutex.withLock {
            // Retrieve the cached source directory or cache a new one
            var sourceDir = rootDownloadsDir.sourceDirs[manga.source]
            if (sourceDir == null) {
                val source = sourceManager.get(manga.source) ?: return
                val sourceUniFile = provider.findSourceDir(source) ?: return
                sourceDir = SourceDirectory(sourceUniFile)
                rootDownloadsDir.sourceDirs += manga.source to sourceDir
            }

            // Retrieve the cached manga directory or cache a new one
            val mangaDirName = provider.getMangaDirName(manga.sourceTitle)
            var mangaDir = sourceDir.mangaDirs[mangaDirName]
            if (mangaDir == null) {
                mangaDir = MangaDirectory(mangaUniFile, neiroKey = folderKey(sourceDir.dir, mangaDirName))
                sourceDir.mangaDirs += mangaDirName to mangaDir
            }

            // Save the chapter directory
            mangaDir.chapterDirs += chapterDirName
        }

        notifyChanges()
    }

    /**
     * Removes a chapter that has been deleted from this cache.
     *
     * @param chapter the chapter to remove.
     * @param manga the manga of the chapter.
     */
    suspend fun removeChapter(chapter: Chapter, manga: Manga) {
        rootDownloadsDirMutex.withLock {
            val sourceDir = rootDownloadsDir.sourceDirs[manga.source] ?: return
            val mangaDir = sourceDir.mangaDirs[provider.getMangaDirName(manga.sourceTitle)] ?: return
            mangaDir.run { chapterDirs -= provider.filesOf(chapter, manga.source, manga.url, neiroKey, chapterDirs) }
        }

        notifyChanges()
    }

    /**
     * Removes a list of chapters that have been deleted from this cache.
     *
     * @param chapters the list of chapter to remove.
     * @param manga the manga of the chapter.
     */
    suspend fun removeChapters(chapters: List<Chapter>, manga: Manga) {
        rootDownloadsDirMutex.withLock {
            val sourceDir = rootDownloadsDir.sourceDirs[manga.source] ?: return
            val mangaDir = sourceDir.mangaDirs[provider.getMangaDirName(manga.sourceTitle)] ?: return
            mangaDir.chapterDirs -= chapters
                .flatMap { mangaDir.run { provider.filesOf(it, manga.source, manga.url, neiroKey, chapterDirs) } }
                .toSet()
        }

        notifyChanges()
    }

    /**
     * Removes a manga that has been deleted from this cache.
     *
     * @param manga the manga to remove.
     */
    suspend fun removeManga(manga: Manga) {
        rootDownloadsDirMutex.withLock {
            val sourceDir = rootDownloadsDir.sourceDirs[manga.source] ?: return
            val mangaDirName = provider.getMangaDirName(manga.sourceTitle)
            if (sourceDir.mangaDirs.containsKey(mangaDirName)) {
                sourceDir.mangaDirs -= mangaDirName
            }
        }

        notifyChanges()
    }

    /**
     * Renames a manga in this cache.
     *
     * @param manga the manga being renamed.
     * @param mangaUniFile the manga's new directory.
     * @param newTitle the manga's new title.
     */
    suspend fun renameManga(manga: Manga, mangaUniFile: UniFile, newTitle: String) {
        rootDownloadsDirMutex.withLock {
            val sourceDir = rootDownloadsDir.sourceDirs[manga.source] ?: return
            val oldMangaDirName = provider.getMangaDirName(manga.sourceTitle)
            var oldChapterDirs: Set<String>? = null
            // Save the old name's cached chapter dirs
            if (sourceDir.mangaDirs.containsKey(oldMangaDirName)) {
                oldChapterDirs = sourceDir.mangaDirs[oldMangaDirName]?.chapterDirs
                sourceDir.mangaDirs -= oldMangaDirName
            }

            // Retrieve/create the cached manga directory for new name
            val newMangaDirName = provider.getMangaDirName(newTitle)
            var mangaDir = sourceDir.mangaDirs[newMangaDirName]
            if (mangaDir == null) {
                mangaDir = MangaDirectory(mangaUniFile, neiroKey = folderKey(sourceDir.dir, newMangaDirName))
                sourceDir.mangaDirs += newMangaDirName to mangaDir
            }

            // Add the old chapters to new name's cache
            if (!oldChapterDirs.isNullOrEmpty()) {
                mangaDir.chapterDirs += oldChapterDirs
            }
        }

        notifyChanges()
    }

    suspend fun removeSource(source: Source) {
        rootDownloadsDirMutex.withLock {
            rootDownloadsDir.sourceDirs -= source.id
        }

        notifyChanges()
    }

    fun invalidateCache(deleteDiskCache: Boolean = true) {
        lastRenew = null
        renewalJob?.cancel()
        renewCache(deleteDiskCache)
    }

    /**
     * Renews the downloads cache.
     */
    private fun renewCache(deleteDiskCache: Boolean = false) {
        // Avoid renewing cache if in the process nor too often
        val isRecent = lastRenew?.let { it + renewInterval >= Clock.System.now() } ?: false
        if (isRecent || renewalJob?.isActive == true) {
            return
        }

        renewalJob = scope.launch(Dispatchers.IO) {
            // The disk index is older than this scan and would replace it if read afterwards
            initJob.join()
            if (deleteDiskCache) diskCacheFile.delete()

            if (lastRenew == null) {
                _isInitializing.emit(true)
            }

            // Try to wait until extensions and sources have loaded
            var sources = emptyList<Source>()
            withTimeoutOrNull(30.seconds) {
                sources = getSources()
            }

            // A stored stub can share its name with an installed source, so a folder can belong to several ids
            val sourceIdsByDirName = sources.groupBy({ provider.getSourceDirName(it).lowercase() }, { it.id })

            rootDownloadsDirMutex.withLock {
                val updatedRootDir = RootDirectory(storageManager.getDownloadsDirectory())

                // Neiro: what can't be listed stays as it was indexed
                val before = rootDownloadsDir
                val rootFiles = updatedRootDir.dir?.listed()
                updatedRootDir.listed = rootFiles != null
                updatedRootDir.names = rootFiles.orEmpty().mapNotNullTo(HashSet()) { it.name }

                updatedRootDir.sourceDirs = rootFiles.orEmpty()
                    .filter { it.isDirectory && !it.name.isNullOrBlank() }
                    .flatMap { dir ->
                        val sourceDir = SourceDirectory(dir)
                        sourceIdsByDirName[dir.name!!.lowercase()].orEmpty().map { it to sourceDir }
                    }
                    .toMap()
                if (rootFiles == null && before.dir?.uri == updatedRootDir.dir?.uri) {
                    rootDownloadsDir = RootDirectory(before.dir, before.sourceDirs)
                    return@withLock
                }

                updatedRootDir.sourceDirs.values.distinct().map { sourceDir ->
                    async {
                        val known = before.sourceDirs.values.find { it.dir?.uri == sourceDir.dir?.uri }?.mangaDirs
                        val files = sourceDir.dir?.listed()
                        if (files == null) {
                            sourceDir.mangaDirs = updatedRootDir.kept(known, before).orEmpty()
                            return@async
                        }
                        sourceDir.mangaDirs = files
                            .filter { it.isDirectory && !it.name.isNullOrBlank() }
                            .associate { it.name!! to MangaDirectory(it, neiroKey = folderKey(sourceDir.dir, it.name)) }

                        sourceDir.mangaDirs.forEach { (name, mangaDir) ->
                            val chapterFiles = mangaDir.dir?.listed()
                            if (chapterFiles == null) {
                                sourceDir.mangaDirs -= name
                                updatedRootDir.kept(known?.get(name), before)?.let { sourceDir.mangaDirs += name to it }
                                return@forEach
                            }
                            val chapterDirs = chapterFiles
                                .mapNotNull {
                                    when {
                                        // Ignore incomplete downloads
                                        it.name?.endsWith(Downloader.TMP_DIR_SUFFIX) == true -> null
                                        // Folder of images
                                        it.isDirectory -> it.name
                                        // CBZ files
                                        it.isFile && it.extension == "cbz" -> it.nameWithoutExtension
                                        // Anything else is irrelevant
                                        else -> null
                                    }
                                }
                                .toSet()

                            mangaDir.chapterDirs = chapterDirs
                        }
                    }
                }
                    .awaitAll()

                rootDownloadsDir = updatedRootDir
            }

            _isInitializing.emit(false)
            neiro.downloads.NotOnSource.onIndexRebuilt(this@DownloadCache, scope, ::notifyChanges)
        }.also {
            it.invokeOnCompletion(onCancelling = true) { exception ->
                if (exception != null && exception !is CancellationException) {
                    logcat(LogPriority.ERROR, exception) { "DownloadCache: failed to create cache" }
                }
                // A cancelled renewal (e.g. from invalidateCache) must not hold off the one replacing it
                if (exception !is CancellationException) lastRenew = Clock.System.now()
                notifyChanges()
            }
        }

        // Mainly to notify the indexing notifier UI
        notifyChanges()
    }

    private suspend fun getSources(): List<Source> {
        return sourceManager.getOnlineSources() + sourceManager.getStubSources()
    }

    private fun notifyChanges() {
        _changes.trySend(Unit)
        updateDiskCache()
    }

    private var updateDiskCacheJob: Job? = null
    private fun updateDiskCache() {
        updateDiskCacheJob?.cancel()
        updateDiskCacheJob = scope.launch(Dispatchers.IO) {
            delay(1.seconds)
            val bytes = rootDownloadsDirMutex.withLock {
                protoBuf.encodeToByteArray(rootDownloadsDir)
            }
            ensureActive()
            try {
                diskCacheFile.writeBytes(bytes)
            } catch (e: Throwable) {
                logcat(
                    priority = LogPriority.ERROR,
                    throwable = e,
                    message = { "Failed to write disk cache file" },
                )
            }
        }
    }
}

/**
 * Class to store the files under the root downloads directory.
 */
@Serializable
private class RootDirectory(
    @Contextual
    val dir: UniFile?,
    @Volatile
    var sourceDirs: Map<Long, SourceDirectory> = mapOf(),
    // Neiro: see DownloadCache.rootListed
    @Volatile
    var listed: Boolean = false,
    // Neiro: see DownloadCache.rootNames
    @Volatile
    var names: Set<String> = emptySet(),
) {
    /** [known], what the index [before] had of a folder that can't be listed. Without it this one isn't complete (Neiro). */
    fun <T> kept(known: T?, before: RootDirectory): T? {
        if (known == null || !before.listed) listed = false
        return known
    }
}

/**
 * Class to store the files under a source directory.
 */
@Serializable
private class SourceDirectory(
    @Contextual
    val dir: UniFile?,
    @Volatile
    var mangaDirs: Map<String, MangaDirectory> = mapOf(),
)

/**
 * Class to store the files under a manga directory.
 */
@Serializable
private class MangaDirectory(
    @Contextual
    val dir: UniFile?,
    // Replaced rather than changed in place, so the lock-free lookups always read a consistent set
    @Volatile
    var chapterDirs: Set<String> = emptySet(),
    // Neiro: the folder in its own index
    val neiroKey: String? = null,
)

private class UniFileAsStringSerializer(private val context: Context) : KSerializer<UniFile?> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("UniFile", PrimitiveKind.STRING)

    // Null fields are skipped by ProtoBuf before reaching this serializer
    override fun serialize(encoder: Encoder, value: UniFile?) {
        encoder.encodeString(value!!.uri.toString())
    }

    override fun deserialize(decoder: Decoder): UniFile? {
        return UniFile.fromUri(context, decoder.decodeString().toUri())
    }
}
